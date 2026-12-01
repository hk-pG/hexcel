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

現在のグリッドでは `indexAt` がこの順に変換し、`reveal` が逆方向をたどる。巨大な論理位置を指定するテストはある。ホイール・スクロールバーで全域を連続移動できるかは [#7](https://github.com/hk-pG/record-hex-editor/issues/7) の検証対象になる。

## 矩形貼り付けの実装例

[#3](https://github.com/hk-pG/record-hex-editor/issues/3) の前提は、[#2](https://github.com/hk-pG/record-hex-editor/issues/2) で複数箇所を1回で確定・Undoできるようにすること。GUIは選択の左上（論理行と列）とレコード長を渡し、[EditSession.paste](../src/main/java/jp/recordhex/core/EditSession.java) がクリップボードのTSV全体を検証する。行・列からバイト位置への変換は WrapLayout に任せる。たとえば残り2セルに `41・42・GG` を貼ると、貼り付け元の3列目のエラーを返し、先頭2セルも履歴も元のままになる。`41・42・43` なら入る2セルを1回の `edit` で反映し、超えた分の切り捨てを通知する。セルごとの `overwrite` を繰り返すと、操作1回と履歴1件の対応が崩れる。

複数バイトの確定は1件のコマンドになり、大きい差分は一時領域へ退避する。行挿入は次の節のとおり、後続バイトの位置移動と値変更を分けて残す。保存を扱う [#6](https://github.com/hk-pG/record-hex-editor/issues/6) では、保存成功後に比較基準を更新し、それ以前の操作にもUndoできるようにする。

## 行挿入

[#5](https://github.com/hk-pG/record-hex-editor/issues/5) の論理バイト列は、読み取り元の区間と挿入区間に分けて持つ。値の上書きはこれまでどおり1件のコマンドで、比較相手はそのバイト自身の基準値（読み取り元のオフセット、または挿入時の 0x20）である。行挿入も1件だが、履歴に残すのは継ぎ目と長さ、その位置で区間を分割したかどうかだけである。後続バイトをコマンドへコピーすると、移動と内容変更の区別が消える。読み取り元のオフセットを保ったまま論理位置だけを後ろへずらすので、移動したバイトは変更マップに入らず変更色にならない。挿入した 0x20 は基準ファイルに無いので、値が 0x20 のままでも変更済みである。

端数の最終行の下では、足りないバイトの 0x20 と新しい1行を同じコマンドで足す。Undo は補完と行を一緒に戻し、分割していた区間は1つに戻す。空のファイルは最初の1行だけを足す。コマンドは既存の一時領域へ退避でき、退避に失敗した挿入は内容も未保存状態も Redo も変えない。

画面は選択中の論理行（Hex 入力と同じく、矩形選択の上端）と現在の W を渡す。バイト位置への変換は WrapLayout が行う。W の変更は表示の折り返しだけで、バイト列も未保存状態も変えない。挿入直後のカーソルは、新しい行の先頭バイトである。

## 文字プレビューと IME 上書き

[#4](https://github.com/hk-pG/record-hex-editor/issues/4) の文字コードは表示設定で、MS932 と UTF-8 を切り替えてもバイト位置は動かない。JTable の 1 行はこれまでどおり 1 レコードで、セルの上段に文字、下段に Hex を描く。表示行を 2 倍にすると [RowWindow](../src/main/java/jp/recordhex/core/RowWindow.java) と論理行の対応が崩れるため、2 段はセルの中に置く。列幅は Hex 2 桁が収まる幅のままで、行高だけ文字と Hex の 2 行分にする。

[RecordText](../src/main/java/jp/recordhex/core/RecordText.java) は渡された 1 レコードだけを復号する。W の隣の行とは結合しない。復号できた文字は先頭バイトに置き、続くバイトの上段は空欄にする。復号できないバイトは、その列ごとに置換文字 U+FFFD を置く。途中で切れた多バイト列も各バイトが U+FFFD になる。継続位置は空欄だがバイトそのものなので、そこを選んで Hex 入力や IME 確定の起点にできる。

Hex の 0-9 と A-F は従来どおり半端な 1 桁で、文字としては書かない。文字の上書きは IME の確定文字列だけで、[EditSession.commitText](../src/main/java/jp/recordhex/core/EditSession.java) が受け取る。先に全体を符号化し、現在のレコードの残りとファイル末尾の両方に収まるときだけ、そのバイト列を 1 回の `edit` にする。符号化できない文字が 1 つでもある、行末を越える、ファイル末尾を越える、のいずれでも 1 バイトも書かず、履歴と Redo は変えない。同じバイトになる確定も履歴を変えない。収まった確定のあと、キャレットは符号化したバイト数だけ進む。未確定の変換文字と半端な Hex 1 桁はグリッドの一時状態で、移動、Esc、フォーカス離脱では破棄する。候補ウィンドウの位置は選択セルの上段を返す。実機での見え方は自動テストと分けて確認する。

## 変更を確かめる場所

| 何を変えたか | 出発点となるテスト |
|---|---|
| 入力の確定・履歴・変更状態 | [EditSessionTest](../src/test/java/jp/recordhex/core/EditSessionTest.java)。操作ごとに単純な参照モデルの全バイトと照合する。 |
| 位置・折り返し・行高の上限 | [LayoutTest](../src/test/java/jp/recordhex/core/LayoutTest.java)。巨大ファイルを作らず、境界の前後を試せる。 |
| キー、選択、描画、Undo後の移動 | [HexGridTest](../src/test/java/jp/recordhex/ui/HexGridTest.java)。EDT上の実際のJTableで、選択したセルと編集対象を照合する。 |
| 文字の区切りと IME 上書き | [RecordTextTest](../src/test/java/jp/recordhex/core/RecordTextTest.java) と [EditSessionTest](../src/test/java/jp/recordhex/core/EditSessionTest.java)。表示・確定・取消は HexGridTest。 |

オフラインのビルド手順とレビュー用サンプルは[README](../README.md)を参照する。画面の変更は、操作手順と期待する結果を添えてmacOSでレビューし、節目に業務用Windowsで確認する。IME・表計算ソフト・保存ダイアログの実機結果は、自動テストの結果と分けて記録する。
