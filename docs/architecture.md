# 設計意図と実装の入口

0.1.1で動く1バイト上書きを例に、初版を実装するときにも保つ境界を示す。利用者から見た振る舞いは[初版の仕様](design.md)、残作業と受け入れ条件は[Issue #1と各作業Issue](https://github.com/hk-pG/record-hex-editor/issues/1)を参照する。

## 1回のキー入力が履歴になるまで

1. [ReviewApp](../src/main/java/jp/recordhex/ui/ReviewApp.java) がファイル、OSクリップボード、ウィンドウの接点を持つ。ファイルを開くと読み取り元とクリップボードを渡してセッションを生成する。テストではこの2つを差し替えられる。
2. [HexGrid](../src/main/java/jp/recordhex/ui/HexGrid.java) が選択と入力中の1桁を持つ。`4_` の段階では描画だけを更新する。次に `1` を押すと論理バイト位置と `0x41` をセッションに渡す。この境界が、入力取消でUndo履歴が増えるのを防ぐ。
3. [EditSession](../src/main/java/jp/recordhex/core/EditSession.java) が現在値を調べ、値が変わるときだけ [EditCommand](../src/main/java/jp/recordhex/core/EditCommand.java) を適用して履歴に積む。表示用の読み出しでは、変更済みの値を優先し、その他は [ByteSource](../src/main/java/jp/recordhex/core/ByteSource.java) から取得する。ファイルはブロック単位で読む。
4. Undo時はセッションがコマンドを逆適用し、対象のバイト位置を返す。グリッドはそこを再表示する。この流れは、GUIのキー操作からもヘッドレステストからも通る。

## 画面の行とファイル位置

| 変換 | 担当 | 理由 |
|---|---|---|
| JTableの表示行（int）とファイルの論理行（long） | [RowWindow](../src/main/java/jp/recordhex/core/RowWindow.java) | 1画面に割り当てる範囲や行高が変わっても、同じ論理行を参照できる。 |
| 論理行・列とバイト位置（long） | [WrapLayout](../src/main/java/jp/recordhex/core/WrapLayout.java) | タブのWがレコードの定義。末尾の空きは `index` が `-1` を返すので、表示・編集で同じ境界判定を使える。 |

現在のグリッドでは `indexAt` がこの順に変換し、`reveal` が逆方向をたどる。表示範囲の行数は、行高を掛けても int に収まる長さで打ち切る。範囲の内側は JTable のスクロールのままで、ホイール、スクロールバー、キー移動が端を超えるときは論理行を要求した行数だけずらす。隣の行を飛ばしたり、同じ行を二つの表示行に割り当てたりしない。

## 矩形貼り付けの実装例

[#3](https://github.com/hk-pG/record-hex-editor/issues/3) の前提は、[#2](https://github.com/hk-pG/record-hex-editor/issues/2) で複数箇所を1回で確定・Undoできるようにすること。GUIは選択の左上（論理行と列）とレコード長を渡し、[EditSession.paste](../src/main/java/jp/recordhex/core/EditSession.java) がクリップボードのTSV全体を検証する。行・列からバイト位置への変換は WrapLayout に任せる。たとえば残り2セルに `41・42・GG` を貼ると、貼り付け元の3列目のエラーを返し、先頭2セルも履歴も元のままになる。`41・42・43` なら入る2セルを1回の `edit` で反映し、超えた分の切り捨てを通知する。セルごとの `overwrite` を繰り返すと、操作1回と履歴1件の対応が崩れる。

複数バイトの確定は1件のコマンドになり、大きい差分は一時領域へ退避する。行挿入は次の節のとおり、後続バイトの位置移動と値変更を分けて残す。保存は次の節のとおり、成功後に比較基準を保存したファイルへ移し、それ以前の操作もUndoできる。

## 行挿入

[#5](https://github.com/hk-pG/record-hex-editor/issues/5) の論理バイト列は、読み取り元の区間と挿入区間に分けて持つ。値の上書きはこれまでどおり1件のコマンドで、比較相手はそのバイト自身の基準値（読み取り元のオフセット、または挿入時の 0x20）である。行挿入も1件だが、履歴に残すのは継ぎ目と長さ、その位置で区間を分割したかどうかだけである。後続バイトをコマンドへコピーすると、移動と内容変更の区別が消える。読み取り元のオフセットを保ったまま論理位置だけを後ろへずらすので、移動したバイトは変更マップに入らず変更色にならない。挿入した 0x20 は基準ファイルに無いので、値が 0x20 のままでも変更済みである。

端数の最終行の下では、足りないバイトの 0x20 と新しい1行を同じコマンドで足す。Undo は補完と行を一緒に戻し、分割していた区間は1つに戻す。空のファイルは最初の1行だけを足す。コマンドは既存の一時領域へ退避でき、退避に失敗した挿入は内容も未保存状態も Redo も変えない。

画面は選択中の論理行（Hex 入力と同じく、矩形選択の上端）と現在の W を渡す。バイト位置への変換は WrapLayout が行う。W の変更は表示の折り返しだけで、バイト列も未保存状態も変えない。挿入直後のカーソルは、新しい行の先頭バイトである。

## 保存

[#6](https://github.com/hk-pG/record-hex-editor/issues/6) の保存は、置き換える実体と同じディレクトリに一時ファイルを書き切ってから原子的に置き換える。シンボリックリンクで開いたときはリンク先のファイルを置き換え、リンク自体は残す。書き込みや置換が失敗したときは一時ファイルを消し、元のファイルと編集と履歴は変えない。原子的な置換ができないときは、非原子の上書きには切り替えない。未保存のままなので、別名保存を選べる。

置換が成功した時点で保存は確定する。そのあと保存先を開き直して比較基準にし、それまで読んでいたチャネルを閉じる。開き直しは繰り返す。閉じることに失敗しても基準は戻さない。履歴はセッションを閉じるまで残る。値コマンドは保存前の基準バイトを書き換えず、適用のたびに今の基準と比べる。保存したファイルのバイトに戻れば、上書きでもUndoでもその差分は消え、ほかに差分が無ければ未保存マークも消える。

保存時点で入っていた行挿入は、基準ファイルの範囲として取り消す。戻したバイトは基準のオフセットを保つので、位置が動いただけでは変更色にならない。取り消したときに範囲内へ残っていた上書きは、挿入をやり直すとき先に戻し、その後のRedoで保存時の値へ戻る。保存後に同じ位置へ同じ 0x20 を入れ直すと、欠いていた基準範囲を戻す。内容が保存ファイルと一致すれば未保存マークも変更色も消える。基準と違うバイト列の挿入は、新しい 0x20 のままである。保存時点でUndoされていた挿入は基準に含まれない。そのやり直しと、保存後に行う別の行挿入は、動いただけのバイトに変更色を付けない。

未確定のHex 1桁はグリッドの一時状態のままなので、保存の前に破棄する。OS標準のFileDialogと上書き確認は画面側で、ヘッドレスのテストは保存処理へパスを渡す。

## 文字プレビューと IME 上書き

[#4](https://github.com/hk-pG/record-hex-editor/issues/4) の文字コードは表示設定で、MS932 と UTF-8 を切り替えてもバイト位置は動かない。JTable の 1 行はこれまでどおり 1 レコードで、セルの上段に文字、下段に Hex を描く。表示行を 2 倍にすると [RowWindow](../src/main/java/jp/recordhex/core/RowWindow.java) と論理行の対応が崩れるため、2 段はセルの中に置く。列幅は Hex 2 桁が収まる幅のままで、行高だけ文字と Hex の 2 行分にする。

[RecordText](../src/main/java/jp/recordhex/core/RecordText.java) は渡された 1 レコードだけを復号する。W の隣の行とは結合しない。復号できた文字は先頭バイトに置き、続くバイトの上段は空欄にする。復号できないバイトは、その列ごとに置換文字 U+FFFD を置く。途中で切れた多バイト列も各バイトが U+FFFD になる。継続位置は空欄だがバイトそのものなので、そこを選んで Hex 入力や IME 確定の起点にできる。

Hex の 0-9 と A-F は従来どおり半端な 1 桁で、文字としては書かない。文字の上書きは IME の確定文字列だけで、[EditSession.commitText](../src/main/java/jp/recordhex/core/EditSession.java) が受け取る。先に全体を符号化し、現在のレコードの残りとファイル末尾の両方に収まるときだけ、そのバイト列を 1 回の `edit` にする。符号化できない文字が 1 つでもある、行末を越える、ファイル末尾を越える、のいずれでも 1 バイトも書かず、履歴と Redo は変えない。同じバイトになる確定も履歴を変えない。収まった確定のあと、キャレットは符号化したバイト数だけ進む。未確定の変換文字と半端な Hex 1 桁はグリッドの一時状態で、移動、Esc、フォーカス離脱では破棄する。候補ウィンドウの位置は選択セルの上段を返す。実機での見え方は自動テストと分けて確認する。

## レコード内の検索

[#8](https://github.com/hk-pG/record-hex-editor/issues/8) の検索は編集ではない。Undo には載せず、[EditSession](../src/main/java/jp/recordhex/core/EditSession.java) の現在値だけを読む。ヒット位置は全件を溜めない。クエリは Hex（空白・タブ・改行を除いた偶数桁）か、現在の文字コードで [RecordText](../src/main/java/jp/recordhex/core/RecordText.java) が符号化したバイト列で、どちらもそのレコードの中だけで次の開始位置を探す。幅をまたぐ並びは不一致にする。

次・前は Enter / F3 と Shift+F3 で、ファイルの端では反対側へ一周する。遠い探索は予算ごとにイベントキューへ戻り、Esc、クエリ、文字コード、レコード長、または内容の世代が変わった回は移動しない。見えている行は描画のたびに照合し、今の一致とそれ以外を塗り分ける。背景の順は入力中、選択、空き、現在のヒット、その他のヒット、変更済み、FF。`00` の Hex は灰色の文字のまま。

## ファイルごとのタブ

[#9](https://github.com/hk-pG/record-hex-editor/issues/9) のタブは、表示順の1枚が1つの [EditSession](../src/main/java/jp/recordhex/core/EditSession.java)、[HexGrid](../src/main/java/jp/recordhex/ui/HexGrid.java)、スクロールペインである。切り替えは部品を作り直さない。カーソル、矩形、縦横のスクロール、検索、Undo はそのタブに残る。W と文字コードは表示設定で、バイト列も履歴も変えない。ファイルを開く最初のタブは 80 と MS932、その次のタブは開いた時点のタブの W と文字コードを引き継ぐ。引数なしのサンプルだけは従来どおり 16 である。同じ正規化パスは読み直さず、そのタブを選ぶ。

Ctrl+Tab は右、Ctrl+Shift+Tab は左へ、端で巡回する。クリックした順には進まない。タブを離れるとき、未確定の Hex 1桁と変換中の文字は破棄する。検索の F3 と Esc は見えているタブだけが受け取る。開く、保存、コピー、貼り付け、Undo、閉じるは OS のメニュー修飾キーに付ける。タブの移動は Ctrl+Tab のままである。

未保存のタブを閉じるときは保存、破棄、キャンセルを選ぶ。保存に失敗したときとキャンセルしたときは、そのタブと元ファイルと履歴を残す。保存できたときと破棄したときは、そのタブだけを閉じる。ウィンドウを閉じるときは、選択中のタブから同じ確認を繰り返し、キャンセルか保存失敗で残りのタブを残す。確認ダイアログは差し替えられるので、ヘッドレスのテストは本番の [ReviewApp](../src/main/java/jp/recordhex/ui/ReviewApp.java) を使う。

## レイアウト（列名とレコード長の保存・再適用）

[#55](https://github.com/hk-pG/record-hex-editor/issues/55) のレイアウトは表示設定で、データのバイト列・未保存マーク・編集履歴に触れない。列名はタブごとの [HexGrid](../src/main/java/jp/recordhex/ui/HexGrid.java) が持ち、`EditSession` には渡さない。列名はレコード内の0始まり1バイト列位置に付き、複数列で同名を許し、空欄は既定の列番号に戻す。見出しは列番号を残して名前を省略表示し、ツールチップで全文を出し、セル幅は広げない。列見出しメニューの「列名を編集」から付ける。レコード長を縮めても有効範囲の列名は同じ列位置に残り、範囲外の名前はタブ内に保持して幅を戻せば戻る。

設定の読み書きはグリッドと分離した [LayoutStore](../src/main/java/jp/recordhex/core/LayoutStore.java) が担い、保存先をテストで差し替えられる。[SavedLayout](../src/main/java/jp/recordhex/core/SavedLayout.java) はキー（保存時のファイル名のみ、ディレクトリを除く、大小文字を区別、拡張子を含む完全一致）、レコード長（既存の1〜16384）、列位置ごとの名前だけを持ち、ファイル内容・絶対パス・文字コード・検索条件を含めない。ユーザー単位の設定ファイルは形式バージョン付きのUTF-8プロパティで、Unicode名を往復する。保存は同じディレクトリの一時ファイルを書き終えてから原子的に置き換え、失敗時は一時ファイルを消して既存設定を保つ。読み込み不能・不正な設定は理由を通知し、ファイルは既存の表示設定で開ける。保存時の幅に収まる名前だけを保存する。

「レイアウトを保存」は現在のファイル名・レコード長・列名を設定に保存し、データの保存とは独立する。ファイル名のないサンプルはファイル名が確定してから保存できる。同じキーは上書きを確認する。別名保存だけでレイアウトを複製しない。**新規タブ**でファイルを開くとき一致する設定を継承や既定より優先し、メニュー・起動時パス・DnDで同じ判断を使う。一致しなければ既存の開き方に従い、すでに開いているタブの再選択は作業中の設定を保つ。「保存済みレイアウト」の検索付きプルダウン（保存時ファイル名の部分一致、大小文字を区別しない）から現在のタブへ適用するとレコード長と列名が一緒に切り替わり、適用先の名前が違ってもよい。適用だけでは保存や自動適用の紐づけを変えない。

適用は既存のレコード長変更と `WrapLayout` の経路を使い、可能なら選択中の論理バイト位置を保持する。設定ストアと照合のテストを先に書き、次にタブ・見出し・プルダウンへ接続する。

## ドラッグ＆ドロップで開く

[#52](https://github.com/hk-pG/record-hex-editor/issues/52) のドロップは、`DataFlavor.javaFileListFlavor` を持つ転送だけをローカルのファイル一覧として読む。[FileDrop](../src/main/java/jp/recordhex/ui/FileDrop.java) がイベントから `Path` の一覧を OS の順に取り出し、[ReviewApp.openDropped](../src/main/java/jp/recordhex/ui/ReviewApp.java) が既存の `openPath` を項目ごとに呼ぶ。一覧の処理は EDT で行い、ネイティブ DnD を持たないヘッドレステストは `openDropped` を直接呼ぶ。全バイトは先読みしない。

通常ファイルだけを開く。フォルダー、存在しないパス、読み込みに失敗した項目は飛ばし、名前と理由をまとめて1回通知する。すべて失敗したときは現在のタブを変えない。新規ファイルは1件ずつタブになり、既存パスは `openPath` が既存タブを選ぶので、カーソル、選択、未保存の編集、履歴はそのまま残る。ドロップは開く操作だけで、移動・削除やグリッドへのバイト貼り付けには使わない。タブ領域と各グリッド、タブがないときの中央領域に DropTarget を付け、ヘッドレスでは作らない。

## 変更を確かめる場所

| 何を変えたか | 出発点となるテスト |
|---|---|
| 入力の確定・履歴・変更状態 | [EditSessionTest](../src/test/java/jp/recordhex/core/EditSessionTest.java)。操作ごとに単純な参照モデルの全バイトと照合する。 |
| 保存・失敗・保存後の基準 | [SaveTest](../src/test/java/jp/recordhex/core/SaveTest.java)。書き込みと置換の失敗を注入し、元ファイルをバイト比較する。 |
| 位置・折り返し・行高の上限 | [LayoutTest](../src/test/java/jp/recordhex/core/LayoutTest.java)。巨大ファイルを作らず、境界の前後を試せる。 |
| キー、選択、描画、Undo後の移動 | [HexGridTest](../src/test/java/jp/recordhex/ui/HexGridTest.java)。EDT上の実際のJTableで、選択したセルと編集対象を照合する。 |
| 文字の区切りと IME 上書き | [RecordTextTest](../src/test/java/jp/recordhex/core/RecordTextTest.java) と [EditSessionTest](../src/test/java/jp/recordhex/core/EditSessionTest.java)。表示・確定・取消は HexGridTest。 |
| 検索の境界・中断・色 | [RecordSearchTest](../src/test/java/jp/recordhex/core/RecordSearchTest.java) と [HexGridTest](../src/test/java/jp/recordhex/ui/HexGridTest.java)。全件リストを作らず、表示中の行だけを塗る。 |
| タブの位置・履歴・閉じる | [ReviewAppTest](../src/test/java/jp/recordhex/ui/ReviewAppTest.java)。表示順の Ctrl+Tab、同じパス、保存失敗とキャンセルをヘッドレスで確認する。 |
| ドロップの一覧処理・失敗のまとめ | [FileDropTest](../src/test/java/jp/recordhex/ui/FileDropTest.java) と [ReviewAppTest](../src/test/java/jp/recordhex/ui/ReviewAppTest.java)。ファイル一覧以外を読まないこと、OS順と最終選択、既存タブの編集・履歴、失敗の1回通知を確認する。 |
| レイアウトの保存・照合・再適用 | [LayoutStoreTest](../src/test/java/jp/recordhex/core/LayoutStoreTest.java)（形式バージョン・Unicode・検証・破損・原子置換失敗・照合）、[HexGridLayoutTest](../src/test/java/jp/recordhex/ui/HexGridLayoutTest.java)（列名・省略・縮小/再拡大・非破壊）、[LayoutReviewAppTest](../src/test/java/jp/recordhex/ui/LayoutReviewAppTest.java)（保存・再起動・自動適用・検索付き適用・上書き取消・既存タブ再選択・書き込み失敗・データ不変）。 |

オフラインのビルド手順とレビュー用サンプルは[README](../README.md)を参照する。画面の変更は、操作手順と期待する結果を添えてmacOSでレビューし、節目に業務用Windowsで確認する。IME・表計算ソフト・保存ダイアログの実機結果は、自動テストの結果と分けて記録する。
