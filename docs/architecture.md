# 設計意図と実装の入口

0.2.0で動く1バイト上書きを例に、初版を実装するときにも保つ境界を示す。利用者から見た振る舞いは[初版の仕様](design.md)、残作業と受け入れ条件は[Issue #1と各作業Issue](https://github.com/hk-pG/hexcel/issues/1)を参照する。

[HexcelApp](../src/main/java/jp/hexcel/ui/HexcelApp.java) は起動時に設定を読み込み、EDT でウィンドウを組み立てる。[MainWindow](../src/main/java/jp/hexcel/ui/MainWindow.java) はタブ、操作欄、メニューの操作と起動時のファイルをつなぐ。[MainWindowHost](../src/main/java/jp/hexcel/ui/MainWindowHost.java) は Swing 部品の配置とウィンドウのイベント登録を受け持つ。[MainWindowFiles](../src/main/java/jp/hexcel/ui/MainWindowFiles.java) はファイルメニューとドロップを文書の生成・開閉処理につなぐ。

## パッケージ構成

- `jp.hexcel.core` はバイト位置とレコード行・列の変換、表示行の窓、文字コード処理を共有する。`core.edit` は編集・履歴・保存・クリップボード、`core.layout` は保存済みレイアウトと出力、`core.search` はレコード内の検索を担当する。`core.layout` と `core.search` は `core.edit` のバイト読み取りなどを使い、各パッケージは必要に応じて `core` を使う。
- `jp.hexcel.ui` は起動・ウィンドウ・タブ・設定の永続化、`ui.grid` は Swing のグリッド・入力・描画を担当する。依存は `ui` から `ui.grid` へ、両者からコア側へ向かう。

## 1回のキー入力が履歴になるまで

1. [HexcelApp](../src/main/java/jp/hexcel/ui/HexcelApp.java) がウィンドウを組み立てる。ファイルを開くと、`FileTabs` が読み取り元とクリップボードを渡してセッションを生成する。テストではこの2つを差し替えられる。
2. [HexGrid](../src/main/java/jp/hexcel/ui/grid/HexGrid.java) が選択を持ち、[GridInput](../src/main/java/jp/hexcel/ui/grid/GridInput.java) に入力を委譲する。入力中の1桁は `GridInput` が持つ。`4_` の段階では描画だけを更新する。次に `1` を押すと論理バイト位置と `0x41` をセッションに渡す。この境界が、入力取消でUndo履歴が増えるのを防ぐ。
3. [EditSession](../src/main/java/jp/hexcel/core/edit/EditSession.java) が操作を検証し、変更を確定するときに [EditCommand](../src/main/java/jp/hexcel/core/edit/EditCommand.java) を作る。[EditPayload](../src/main/java/jp/hexcel/core/edit/EditPayload.java) が値変更・挿入・削除のペイロードのサイズ計算と符号化を担当する。コマンドは適用処理、Undo/Redo のカーソル位置、削除範囲の復元や保存済み挿入の再適用に必要な状態を持つ。[EditHistory](../src/main/java/jp/hexcel/core/edit/EditHistory.java) が Undo/Redo と履歴予算を管理する。メモリに収まらない履歴は、[HistorySpill](../src/main/java/jp/hexcel/core/edit/HistorySpill.java) が一時ファイルに書き出す。一時ディレクトリは最初の退避で作り、履歴を閉じるときに削除する。一時領域への退避を済ませてからコマンドを適用し、成功後に1件を Undo に積んで Redo を破棄する。セッションは読み取り元と論理バイト列を持ち、表示用の読み出しでは変更済みの値を優先する。それ以外の値は [ByteSource](../src/main/java/jp/hexcel/core/edit/ByteSource.java) からブロック単位で読む。
4. Undo 時は `GridEdits` がセッションにコマンドの逆適用を依頼する。セッションは対象のバイト位置を返し、グリッドはそこを再表示する。この流れは、GUIのキー操作からもヘッドレステストからも通る。

## 画面の行とファイル位置

| 変換 | 担当 | 理由 |
|---|---|---|
| JTableの表示行（int）とファイルの論理行（long） | [RowWindow](../src/main/java/jp/hexcel/core/RowWindow.java) | 1画面に割り当てる範囲や行高が変わっても、同じ論理行を参照できる。 |
| 論理行・列とバイト位置（long） | [WrapLayout](../src/main/java/jp/hexcel/core/WrapLayout.java) | タブのWがレコードの定義。末尾の空きは `index` が `-1` を返すので、表示・編集で同じ境界判定を使える。 |

[GridGeometry](../src/main/java/jp/hexcel/ui/grid/GridGeometry.java) は現在の `WrapLayout`、`RowWindow`、表示設定とセル寸法を持つ。折り返し、寸法変更、編集後のサイズ変更を表に反映する。[GridNavigation](../src/main/java/jp/hexcel/ui/grid/GridNavigation.java) は論理キャレットと Swing の選択を同期する。`indexAt` は表示行からバイト位置に変換し、`reveal` は逆方向をたどる。窓の行数は、行高を掛けても int に収まる長さで打ち切る。隣の行を飛ばしたり、同じ行を二つの表示行に割り当てたりしない。窓をずらしたときは、キャレットが窓内に残る場合は同じ論理行と列に置き直し、窓外に出た場合は論理位置を保持する。表と行見出しは再描画する。

[GridRowHeader](../src/main/java/jp/hexcel/ui/grid/GridRowHeader.java) はスクロールペインの行見出しで、表示範囲に入る行だけを描く。各行には、表示行を `RowWindow` で変換した論理行番号を1始まりで表示する。

[GridScrolling](../src/main/java/jp/hexcel/ui/grid/GridScrolling.java) は `Host` から現在の窓、ビューポート、行高などの寸法、窓移動と表更新の操作を受け取る。縦ホイールはビューポートを動かせる整数行を先に使い、残りの行だけ窓をずらす。Shift付きのホイールはスクロールペインへ転送する。境界スクロールバーはピクセル要求から窓の移動行数と余りを計算し、実際に動いた行数に合わせてビューポートの位置を決める。Page Up／Down は `GridScrolling` が求めた表示行数を使い、論理キャレットの移動は `GridNavigation` が行う。

[GridScrollingHost](../src/main/java/jp/hexcel/ui/grid/GridScrollingHost.java) は現在の窓と表の寸法を参照し、窓移動を `GridNavigation` に委ねる。

`HexGrid` の Swing 接続フックが `GridScrolling` に境界モデルの装着・取り外しを委ねる。取り外し時は現在値と範囲を標準モデルへ渡す。

### データセルの描画と文字プレビュー

[GridCellValues](../src/main/java/jp/hexcel/ui/grid/GridCellValues.java) は `GridNavigation` で表示行・列を論理バイト位置へ変換し、[GridCellRenderer](../src/main/java/jp/hexcel/ui/grid/GridCellRenderer.java) にセル単位の参照結果を渡す。レンダラーは現在の寸法、パレット、入力・検索・変更状態と文字列を受け取り、Swing が渡す選択状態と合わせて配色と描画を決める。読み取りに失敗したバイトは Hex 側に `!` とツールチップを表示し、末尾の空きセルには文字も入力枠も出さない。状態ごとの背景色、文字色、罫線、見出しの色は、テーマごとの [GridPalette](../src/main/java/jp/hexcel/ui/grid/GridPalette.java) が持つ。ライトでは通常セルと見出しにシステム Look and Feel の色を使い、ダークではパレットの色を使う。

[GridMetrics](../src/main/java/jp/hexcel/ui/grid/GridMetrics.java) が、Hex 2桁、代表的なプレビュー字形、見出し番号、余白と罫線をもとに全データ列共通の幅を決める。[GlyphText](../src/main/java/jp/hexcel/ui/grid/GlyphText.java) が主フォントと代替フォントを同じ規則で選ぶため、幅の計測、描画、IME キャレットの前進幅が揃う。描画は各段の余白内でクリップする。2段表示では上段に文字、下段に Hex を描き、クリック判定と入力枠に共通の段境界を使う。入力枠は文字の描画後に対象段の内側へ引く。Hex のみの表示では Swing のフォーカス枠とその余白を使う。

[GridPreview](../src/main/java/jp/hexcel/ui/grid/GridPreview.java) は論理行番号をキーに [RecordText](../src/main/java/jp/hexcel/core/RecordText.java) の結果を1行分だけ保持する。読めないバイトを境に読める連続区間を復号し、読めない位置と文字の継続位置は空欄にする。別の論理行を表示するとキャッシュを入れ替える。文字コードや W の変更、バイト編集、貼り付け、履歴操作、行の挿入・削除で無効化する。貼り付け・履歴操作・行編集では `GridEdits` がグリッドに無効化を依頼する。

[GridTableModel](../src/main/java/jp/hexcel/ui/grid/GridTableModel.java) は現在の窓を Swing の表モデルとして公開し、確定前の Hex 1 桁を含むセル値と列見出しを返す。[GridAppearance](../src/main/java/jp/hexcel/ui/grid/GridAppearance.java) は表と見出しにパレットを適用し、列幅を設定する。[GridPositionSummary](../src/main/java/jp/hexcel/ui/grid/GridPositionSummary.java) は論理カーソルと選択範囲、ファイルサイズを状態欄の文字列に整形する。

### Swing イベントの登録

[GridEventWiring](../src/main/java/jp/hexcel/ui/grid/GridEventWiring.java) は、`HexGrid` が初回の折り返しと寸法の適用を終えた後に、表・列見出しのフォント、行・列の選択、フォーカス、キー、ホイール、階層変更の順に登録する。表と列見出しのフォント通知では、その時点のフォントを渡して `GridGeometry` に寸法の再計算を依頼する。寸法適用中の選択通知は無視し、通常の通知は論理選択を更新してから、移動に伴う未確定入力の取消を行う。

キー割り当ては Hex 入力、Esc、Enter／F3、Shift+F3、上下、Page Up／Down、Ctrl または Cmd と C／V を従来の操作に結び付ける。ページの行数はキー操作時に求める。ホイールは `GridScrolling` が処理する。親の変更ではビューポートの追跡を更新してから境界モデルを装着し、表示状態の変更では復元を予約する。両方の通知を一度に受けた場合もこの順で処理する。

配線は表の構築時に行い、登録したリスナーは表・列見出し・選択モデルと同じ寿命を持つ。配線クラスはフィールドを持たず、表を Swing の登録先として受け取る。処理はコールバックと既存の担当部品へ委譲する。Swing が呼ぶマウス・キー・IME・スクロールペイン接続などのオーバーライドは `HexGrid` に置く。

### 寸法変更時の表示位置と選択

[GridViewState](../src/main/java/jp/hexcel/ui/grid/GridViewState.java) は、先頭可視セルの論理行・列とセル内のピクセルオフセット、両軸の選択範囲・anchor・lead、窓外の論理キャレットを持つ。表示設定やテーマによる寸法変更では、状態を退避し、`HexGrid` が `GridMetrics` と新しい仮想窓を適用してから復元する。表示位置の復元に窓の移動が必要なら、`HexGrid` が窓を動かして表モデルへ通知し、その後にビューポートと選択を復元する。オフセットと表示位置は新しいセル・表示範囲の端に収め、anchor と lead は次の Shift 選択に引き継ぐ。

テーマ切替では、`WindowTheme` が各グリッドの `GridControls.beginThemeUpdate` を呼び、表示位置と選択を退避してから Swing の UI デリゲートを更新する。配色後の `finishThemeUpdate` でグリッドの寸法を再計算し、退避した状態を復元する。

非表示タブなど、ビューポートの寸法がまだ確定しない場合は表示位置を保留し、再表示や寸法の通知で復元を試みる。`GridViewState` が現在のビューポートの変更リスナーを登録し、接続先が変わると古いリスナーを外す。予約した処理は EDT で保留状態とその時点のビューポートを確認する。寸法適用・復元中は `GridViewState` が選択通知からの再入を抑え、その処理中とスクロール反映中は `GridScrolling` が境界処理の再入を抑える。

寸法適用時の `restoreAfterResize` は、`applyPendingView` の後に `selection.restore(saved)` を呼ぶ。表示位置が保留のままでも、同じ回で選択を復元する。`queueRestore` が予約した遅延処理では、保留していた表示位置を適用できた場合にだけ、その処理で退避した選択を復元する。

W を変更する際は、`GridGeometry.rewrap` が旧 `WrapLayout` で選択中のバイト位置を求める。新しい幅と仮想窓を適用した後、新しい `WrapLayout` で同じバイトを再表示する。

[GridViewStateHost](../src/main/java/jp/hexcel/ui/grid/GridViewStateHost.java) は `GridViewState` に現在の窓、選択モデル、ビューポートを渡し、復元で窓が動いたときに表モデルへ通知する。

## ウィンドウの表示設定

ウィンドウは `HexGrid.controls()` で得た [GridControls](../src/main/java/jp/hexcel/ui/grid/GridControls.java) を通じて、タブの編集、表示設定、検索条件の照会、保存済みレイアウトの適用を依頼する。`GridControls` は操作をグリッド内部の担当部品に委譲し、スクロールペインへ組み込む行見出しを `JComponent` として渡す。

[WindowSettings](../src/main/java/jp/hexcel/ui/WindowSettings.java) は現在の `GridDisplay` と `GridFonts` を持つ。起動時は `ThemeStore` と `GridDisplayStore` から EDT 外で順に読み、読込結果を `SwingUtilities.invokeLater` で `HexcelApp` に渡す。[WindowTheme](../src/main/java/jp/hexcel/ui/WindowTheme.java) は EDT で最初のウィンドウを生成する前に Look and Feel を導入し、失敗時はライトの導入を試みる。`HexcelApp` は表示設定を初期化してから最初のタブを開く。テーマはライトとダークの2つで、[AppTheme](../src/main/java/jp/hexcel/ui/AppTheme.java) が表す。ライトはシステム標準の Look and Feel を使い、ダークは JDK の Metal に [DarkMetalTheme](../src/main/java/jp/hexcel/ui/DarkMetalTheme.java) の配色を設定する。保存値が `dark` 以外ならライトとして扱う。

[GridDisplayDialogs](../src/main/java/jp/hexcel/ui/grid/GridDisplayDialogs.java) が現在値とフォント候補を受け取り、プレビュー付きの設定パネルをウィンドウに表示する。パネル本体は [GridSettingsPanel](../src/main/java/jp/hexcel/ui/grid/GridSettingsPanel.java) で、1段の高さ（自動・手動）、データセルの Hex と文字プレビューのフォント、2段の見本、実際に適用される段の高さを表示する。確定すると入力値を返し、キャンセルすると破棄する。キャンセル時は現在値を保つ。表示設定を確定すると、`WindowSettings` が現在値を更新し、`ViewActions` が各タブに適用する。適用後に `WindowSettings` が保存を要求する。新規タブはその時点の表示設定とフォントを参照する。新規タブのグリッドとスクロールペインには `WindowTheme` が現在の配色を適用する。

`WindowTheme` は稼働中のテーマを保持する。切替時は `ViewActions` から対象コンテナ、メニューバー、全タブのグリッドとスクロールペインを受け取り、Look and Feel 導入 → 位置の退避 → UI デリゲート更新 → 配色と寸法・位置の復元の順で処理する。失敗時は以前のテーマを再導入して再描画を試み、復旧も失敗した場合は元の例外に追加する。`ViewActions` は更新結果を受けて `AppMenus` に現在値を渡してメニュー選択を同期し、切替成功時のみ `WindowSettings` に保存を要求する。切替失敗時のエラー表示も `ViewActions` が担当する。

書込は [SettingsPersistence](../src/main/java/jp/hexcel/ui/SettingsPersistence.java) の共通ワーカーが EDT 外で直列に実行し、ウィンドウを閉じた後も待機中の書込を完了する。Java Preferences のノードは `/jp/hexcel/ui` で、既存ストアが `theme` と `gridDisplay` を従来の形式で読み書きする。保存時の flush が失敗したら、以前の値を復元して再度 flush する。以前のキーがなければキーを削除し、復元も確認できなかった場合はその旨を例外に含める。失敗はワーカーから EDT に戻し、`WindowSettings` が設定ごとの書込要求世代を照合して最新の要求だけを通知する。画面には適用済みの設定を保つ。

[ViewActions](../src/main/java/jp/hexcel/ui/ViewActions.java) は表示メニューで選んだ寸法とテーマをウィンドウと各タブに適用し、設定の永続化を依頼する。

## グリッドの編集操作

[GridEdits](../src/main/java/jp/hexcel/ui/grid/GridEdits.java) はタブのコピー、貼り付け、Undo／Redo、行挿入・削除を受け持つ。メニューは `GridControls` を経由し、`GridEventWiring` が登録する JTable のキー割り当ては直接、同じ `GridEdits` を呼ぶ。各操作は同じタブの `EditSession` に一度だけ渡す。比較基準と履歴はセッションが管理し、保存後も同じ編集経路を使う。

[GridEditsHost](../src/main/java/jp/hexcel/ui/grid/GridEditsHost.java) は現在のレコード長と論理選択を操作時に `GridEdits` へ渡す。未確定入力の取消、プレビュー・検索の無効化、仮想行窓と寸法の反映、位置の表示、選択解除、再描画もグリッド経由で行う。貼り付けは連続選択の左上と寸法を取得してから未確定入力を取り消す。セッションへの適用後にプレビューと状態表示を更新し、複数セルの貼り付け寸法はフッター、警告や失敗は従来のダイアログで通知する。Undo／Redo は入力取消とプレビューの無効化を先に行い、履歴適用後にサイズと対象位置を反映する。行挿入・削除は入力取消の後に対象行を取得し、操作後は検索、サイズ、キャレットの順に反映する。全バイトを削除したときは窓外のキャレットと表の選択も解除する。

## クリップボード操作と矩形貼り付けの実装例

[SessionClipboard](../src/main/java/jp/hexcel/core/edit/SessionClipboard.java) が単一バイトの大文字2桁コピー、矩形TSVのコピーと貼り付け、文字の確定を担当する。矩形コピーは `TsvCopy` で空きセルを空欄にして LF で行を区切る。1列コピーの最終行が空欄のときだけ、その行を落とさないため `SessionClipboard` が終端 LF を1つ足す。外部TSVの終端を1つ除外する規則は変えない。貼り付けは文字列を取得してから `TsvPaste` で検証する。クリップボードが利用できない場合はテキストなしを返す。貼り付けの結果は [PasteResult](../src/main/java/jp/hexcel/core/edit/PasteResult.java) が、適用・不正なセル・文字列なし・選択範囲による拒否の区別と、不正なセルの1始まりの行・列、1セル起点時の切り捨て、複数選択時の適用寸法を返す。画面に出す日本語の文言も `PasteResult` が作り、通知が不要なときは `null` を返す。

`EditSession` は公開入口と論理バイト列・履歴・リビジョンを持つ。`SessionClipboard` には注入された [ClipboardPort](../src/main/java/jp/hexcel/core/edit/ClipboardPort.java) と、サイズ取得・1バイト読み取り・一括編集のコールバックを渡す。読み取りは操作時の論理バイト列を参照するため、保存で読み取り元が切り替わった後も現在値を使う。確定する変更は `EditSession.edit` が適用し、その成功後にリビジョンを進める。

`HexcelApp` が取得した OS のクリップボードを、`MainWindow` がウィンドウごとに一度 [AwtClipboardPort](../src/main/java/jp/hexcel/ui/AwtClipboardPort.java) で包む。`MainWindowFiles` を経由して `FileTabs` に渡し、すべてのタブのセッションで同じポートを共有する。文字列を読めない場合は `null` を返し、空文字列はそのまま貼り付けの検証に渡す。コア・グリッドの単体テストと非機能試験では [MemoryClipboard](../src/test/java/jp/hexcel/testing/MemoryClipboard.java) を注入する。

[#3](https://github.com/hk-pG/hexcel/issues/3) の前提は、[#2](https://github.com/hk-pG/hexcel/issues/2) で複数箇所を1回で確定・Undoできるようにすること。GUIは選択の左上（論理行と列）、行数・列数、レコード長を渡し、[EditSession.paste](../src/main/java/jp/hexcel/core/edit/EditSession.java) から `SessionClipboard` に渡す。空欄は書き換えず、右端やファイル末尾からはみ出す欄も含めてTSV全体を検証する。行・列からバイト位置への変換は WrapLayout に任せる。たとえば残り2セルに `41・42・GG` を貼ると、貼り付け元の3列目のエラーを返し、先頭2セルも履歴も元のままになる。`41・42・43` なら入る2セルを1回の `edit` で反映し、超えた分の切り捨てを通知する。セルごとの `overwrite` を繰り返すと、操作1回と履歴1件の対応が崩れる。

この切り捨ては1セルを起点にした場合だけ。複数セルを選んだ場合、`TsvSelectionPaste` は不正値を先に調べ、`TsvTiling` が寸法一致・整数倍の敷き詰めと1列選択の行起点例外を扱う。列数が不揃いな入力を埋め合わせない。配置前に非空欄だけを対象に、各TSVセルの最も右下にある繰り返し位置が有効か、空欄以外の書き込み候補が25万セル以内かを検査する。元TSVは複製せず、疎な書き込み先と値を1つの `Plan` に入れ、`edit` を1回呼ぶ。

複数バイトの確定は1件のコマンドになり、大きい差分は一時領域へ退避する。行挿入は次の節のとおり、後続バイトの位置移動と値変更を分けて残す。保存は次の節のとおり、成功後に比較基準を保存したファイルへ移し、それ以前の操作もUndoできる。

## 行挿入

[#5](https://github.com/hk-pG/hexcel/issues/5) の論理バイト列は、読み取り元の区間と挿入区間に分けて持つ。値の上書きはこれまでどおり1件のコマンドで、比較相手はそのバイト自身の基準値（読み取り元のオフセット、または挿入時の 0x20）である。行挿入も1件だが、履歴に残す挿入範囲は継ぎ目と長さで表す。隣接する未保存の挿入は同じ区間にまとめ、Undo はその中から該当コマンドの範囲を取り除く。[LogicalBytes](../src/main/java/jp/hexcel/core/edit/LogicalBytes.java) は読み取り元と基準値を管理し、区間と上書きを同じスプライスで更新する。[ByteSpans](../src/main/java/jp/hexcel/core/edit/ByteSpans.java) は区間を論理位置順に持ち、二分探索、分割・結合、論理開始位置の再配置、元オフセットを保持した範囲の切り出しを担当する。履歴は引き続き `SourceGap` と `RemovedRange` を保持する。[ByteOverrides](../src/main/java/jp/hexcel/core/edit/ByteOverrides.java) は論理位置順の上書き値を持ち、範囲内の上書きを相対位置で退避・復元し、継ぎ目以降のキーだけを移動する。後続バイトをコマンドへコピーすると、移動と内容変更の区別が消える。読み取り元のオフセットを保ったまま論理位置だけを後ろへずらすので、移動したバイトは変更マップに入らず変更色にならない。挿入した 0x20 は基準ファイルに無いので、値が 0x20 のままでも変更済みである。

削除と保存済み挿入の取消では、`LogicalBytes` 内の `HeldRange` が切り出した区間と相対位置の上書きをまとめる。切り出しは区間の計画を作り、上書きを退避して後続のキーを移動してから、区間の変更を反映する。復元は後続の上書きを先に移動し、区間を戻してから退避した上書きを戻す。保存済み挿入の穴を再利用できるのは、穴の長さが挿入長と一致し、基準値がすべて 0x20 の場合である。削除の復元では読み取り元の参照が同じ間は元の区間と上書きを戻し、参照が変わった場合は退避したバイト値を挿入する。

端数の最終行の下では、足りないバイトの 0x20 と新しい1行を同じコマンドで足す。Undo は補完と行を一緒に取り除き、隣り合った元ファイルの区間が連続していれば結合する。空のファイルは最初の1行だけを足す。コマンドは既存の一時領域へ退避でき、退避に失敗した挿入は内容も未保存状態も Redo も変えない。

画面は選択中の論理行（Hex 入力と同じく、矩形選択の上端）と現在の W を渡す。バイト位置への変換は WrapLayout が行う。W の変更は表示の折り返しだけで、バイト列も未保存状態も変えない。挿入直後のカーソルは、新しい行の先頭バイトである。

[ByteSplices](../src/main/java/jp/hexcel/core/edit/ByteSplices.java) は挿入・削除とその復元で、読み取り元を指す区間と編集後の値の論理位置を揃える。

## レコードを削除

[#54](https://github.com/hk-pG/hexcel/issues/54) の「レコードを削除」は行挿入の逆のスプライスである。画面は選択中の論理行の範囲（1セルならその行、矩形なら上下端を含む全行、列にかかわらず）と現在の W を `EditSession.deleteRecords` に渡す。バイト範囲の計算は `WrapLayout.recordRange` に集約し、開始位置と長さは `long` で扱う。空ファイルまたは論理選択がないときは無効にする。最終行が端数なら存在するバイトだけを削除し、全行を削除すると0バイトになる。矩形選択は解除し、後続レコードがあれば元の削除先頭行の第1列、末尾の削除なら残った最終行の第1列、空になれば選択解除する。未確定の Hex 1桁と IME 変換は削除時に取り消し、確認ダイアログは設けない。セル単位の削除ボタン・ショートカットは含めず、専用メニューから実行する。削除後はプレビュー、検索、グリッド行数を更新する。

1回の `EditCommand` で `LogicalBytes` の範囲を削除する。履歴には削除先頭位置と長さ（編集時のバイト位置・長さ）を残し、後続領域やファイル全体はコピーしない。削除範囲の元ファイル由来・上書き済み・挿入済みのバイトが混在しても、区間と上書き情報を退避して1回のUndoで正確に復元する。Undoは元の位置にバイトを復元し復元した先頭行へ移り、Redoは同じバイト範囲を再度削除する。間にレコード長を変えても履歴上の削除範囲は編集時のバイト位置・長さで決まる。前に詰まっただけのバイトには変更色を付けず、すでに上書きされていた残存バイトは変更色を保持する。履歴確保（一時領域退避）に失敗した場合は内容・変更状態・既存のUndo/Redoを維持する。保存後も履歴を使え、比較基準は最後に成功した保存で、保存内容に戻れば未保存表示が消える。保存失敗時の元ファイルと比較基準の扱いは、次の節のとおり置換の成否で決まる。画面は論理行と幅だけを渡し、表示範囲の移動で削除対象が変わらない。

## 保存

[FileActions](../src/main/java/jp/hexcel/ui/FileActions.java) は保存先の選択と上書き確認を行い、`EditSession` に書き込みを依頼する。原子的に置き換えられなければ別名保存を提案する。書き込み前に未確定入力を取り消し、保存に成功したら文書名を更新する。書き込みを試みた後はグリッドを再描画し、`MainWindowDisplay` が見出しを更新し、対象が選択中の文書ならタイトル・状態欄・操作の有効状態も更新する。

[SessionSave](../src/main/java/jp/hexcel/core/edit/SessionSave.java) は保存ごとに作られる。保存先がシンボリックリンクなら、その実体と同じディレクトリに一時ファイルを作る。[SaveIo](../src/main/java/jp/hexcel/core/edit/SaveIo.java) が論理バイト列を書き切り、権限を設定してから実体を原子的に置き換える。リンクは残る。開いている同じファイルへの置換がI/Oエラーで失敗した場合は、古い読み取り元を閉じて1回再試行する。原子的な置換ができない場合は `AtomicReplaceException` を返し、非原子の上書きには切り替えない。未保存のままなので、画面で別名保存を提案する。

置換成立前の失敗では、元のファイルと編集と履歴は変わらない。`SessionSave` が一時ファイルの削除を試みる。再試行のために読み取り元を閉じていた場合は、`EditSession` が元ファイルを開いて既存の論理バイト列に読み取り元を再接続する。削除や再接続時のI/Oエラーは保存例外の抑制例外に加わる。比較基準、紐付けパス、Undo/Redo履歴の保存点は更新しない。

置換成立後、`SessionSave` は保存済みファイルを最大3回開き直す。開けた時点で `EditSession` が読み取り元と比較基準を切り替え、`EditHistory` が挿入コマンドを新しい基準に合わせる。その後に紐付けパスを更新し、`SessionSave` が古い読み取り元を解放する。解放時のI/Oエラーは新しい基準に影響しない。開き直しが3回ともI/Oエラーになった場合は、ファイルは置換済みのまま、セッションの基準とパスは更新前のままで、最後のI/Oエラーを原因とする保存例外を返す。

履歴はセッションを閉じるまで残る。値コマンドは適用のたびに今の基準と比べる。保存したファイルのバイトに戻れば、上書きでもUndoでもその差分は消え、ほかに差分が無ければ未保存マークも消える。初版仕様は保存のIssueを参照。 [#6](https://github.com/hk-pG/hexcel/issues/6)

保存時点で入っていた行挿入は、基準ファイルの範囲として取り消す。戻したバイトは基準のオフセットを保つので、位置が動いただけでは変更色にならない。取り消したときに範囲内へ残っていた上書きは、挿入をやり直すとき先に戻し、その後のRedoで保存時の値へ戻る。保存後に同じ位置へ同じ 0x20 を入れ直すと、欠いていた基準範囲を戻す。内容が保存ファイルと一致すれば未保存マークも変更色も消える。基準と違うバイト列の挿入は、新しい 0x20 のままである。保存時点でUndoされていた挿入は基準に含まれない。そのやり直しと、保存後に行う別の行挿入は、動いただけのバイトに変更色を付けない。

未確定のHex 1桁はグリッドの一時状態のままなので、保存の前に破棄する。OS標準のFileDialogと上書き確認は画面側で、ヘッドレスのテストは保存処理へパスを渡す。

POSIX ファイルシステムでは、[SaveIo.preservePermissions](../src/main/java/jp/hexcel/core/edit/SaveIo.java) が一時ファイルを書き終えた後・原子的置換の前に `rwx` 9ビットを設定し、置換失敗時は一時ファイルを消して元ファイルとセッションを保持する（ACL・所有者・拡張属性は対象外、非 POSIX 環境では変更しない）。現行実装の優先順は、開いていた元ファイルが存在すれば上書き・新規の別名保存・既存ファイルへの別名保存のいずれも元ファイルのモードを引き継ぎ、元ファイルが無い（メモリ起点や元ファイル削除済み）場合のみ既存保存先のモードを維持し、新規作成時は一時ファイルの既定モードになる（[SaveTest.savedFileInheritsOriginalMode](../src/test/java/jp/hexcel/core/edit/SaveTest.java)）。

## 文字プレビューと IME 上書き

[#4](https://github.com/hk-pG/hexcel/issues/4) の文字コードは表示設定で、MS932 と UTF-8 を切り替えてもバイト位置は動かない。JTable の 1 行はこれまでどおり 1 レコードで、セルの上段に文字、下段に Hex を描く。表示行を 2 倍にすると [RowWindow](../src/main/java/jp/hexcel/core/RowWindow.java) と論理行の対応が崩れるため、2 段はセルの中に置く。列幅は Hex 2 桁が収まる幅のままで、行高だけ文字と Hex の 2 行分にする。

[GridInput](../src/main/java/jp/hexcel/ui/grid/GridInput.java) は未確定の Hex 1 桁、変換文字列、入力段、フォーカス状態を持つ。[HexGrid](../src/main/java/jp/hexcel/ui/grid/HexGrid.java) は Swing の入力イベントを受け、[GridInputHost](../src/main/java/jp/hexcel/ui/grid/GridInputHost.java) を介して論理編集位置、W、文字コード、現在の寸法、対象セルの矩形と画面座標への変換、キャレット移動と描画更新に必要な操作を渡す。入力イベントと取消は EDT 上で処理する。

文字プレビューがオンでグリッドに入力フォーカスがあるとき、[GridCellRenderer](../src/main/java/jp/hexcel/ui/grid/GridCellRenderer.java) は `GridInput` が返す入力段を、実際の編集対象セルだけに描く。上段クリックで文字、下段クリックで Hex に切り替わり、クリック判定と枠の境界は `GridMetrics` で揃える。レンダラーは文字の後に枠を描く。選択移動・スクロール・フォーカス・タブ切替で再描画し、空きセル、画面外の論理セル、未フォーカス、プレビュー無効では枠を出さない。

[RecordText](../src/main/java/jp/hexcel/core/RecordText.java) は渡された 1 レコードだけを復号する。W の隣の行とは結合しない。復号できた文字は先頭バイトに置き、続くバイトの上段は空欄にする。復号できないバイトは、その列ごとに置換文字 U+FFFD を置く。途中で切れた多バイト列も各バイトが U+FFFD になる。継続位置は空欄だがバイトそのものなので、そこを選んで Hex 入力や IME 確定の起点にできる。

Hex 段では 0–9 と A–F を 2 桁で確定する。文字段では Ctrl・Meta・Alt を伴わない `KEY_TYPED` で入力された文字を直接確定する。直接入力も IME の確定文字列も [EditSession.commitText](../src/main/java/jp/hexcel/core/edit/EditSession.java) に渡す。`SessionClipboard` は先に全体を符号化し、現在のレコードの残りとファイル末尾の両方に収まるときだけ、そのバイト列を 1 回の `edit` にする。符号化不能、行末超過、ファイル末尾超過では入力全体を拒否し、同値入力と同様に履歴と Redo を保持する。確定後は符号化したバイト数だけ進み、ファイル末尾に達したら最後のバイトに留める。結果は [TextCommit](../src/main/java/jp/hexcel/core/edit/TextCommit.java) が、適用・同値・拒否の状態と符号化したバイト数で返す。拒否したときは長さを0にする。

移動、Esc、フォーカス離脱、保存の書き込み前に未確定の入力を破棄する。文字コードの変更では変換中の文字だけを破棄する。`GridInput` は変換状態を消してから Swing の `InputContext.endComposition` を呼び、その呼び出し中に同期して届く確定イベントを無視する。再入ガードは `finally` で解除する。通常の IME イベントに確定と変換の両方が含まれるときは、確定とキャレット移動を済ませてから残りの変換文字を現在の選択位置に置く。

`GridInput` の `InputMethodRequests` は、選択セルの上段と変換文字内の挿入位置から候補ウィンドウの基準位置を返す。挿入位置の指定がなければ変換文字の末尾を使い、変換文字がなければ上段の左余白を起点とする。字形の送りと右端の制限には描画と同じ `GridMetrics` と `GlyphText` を使い、グリッドの表示中は画面座標に変換する。

## レコード内の検索

[#8](https://github.com/hk-pG/hexcel/issues/8) の検索は編集ではない。Undo には載せず、[EditSession](../src/main/java/jp/hexcel/core/edit/EditSession.java) の現在値だけを読む。ヒット位置は全件を溜めない。[RecordSearch](../src/main/java/jp/hexcel/core/search/RecordSearch.java) は、クエリのバイト列がレコード内に収まる開始位置を探す。[RecordSearchCandidates](../src/main/java/jp/hexcel/core/search/RecordSearchCandidates.java) がレコード内に収まるかを判定し、収まらない位置を飛ばす候補を計算する。幅をまたぐ並びは不一致にする。

Hex クエリは [HexSearchQuery](../src/main/java/jp/hexcel/core/search/HexSearchQuery.java) が解釈する。空白・タブ・LF・CR を読み飛ばし、大小文字の Hex 数字だけが正の偶数桁あることを確認してからバイト列に詰める。呼び出し口は `RecordSearch.parseHex` で、不正なクエリには `null` を返す。文字列クエリは現在の文字コードで [RecordText](../src/main/java/jp/hexcel/core/RecordText.java) が符号化する。

次・前は Enter / F3 と Shift+F3 で、ファイルの端では反対側へ一周する。各タブの [GridSearch](../src/main/java/jp/hexcel/ui/grid/GridSearch.java) はクエリ、モード、符号化したバイト列、探索の世代と予算、現在のヒットを持つ。グリッドは文字コードと、現在の W・キャレットの取得、未確定入力の取消、ヒット位置の表示と再描画に必要な操作を渡す。

探索は予算ごとに EDT のイベントキューへ戻り、`RecordSearch` が返す候補位置から再開する。各チャンクと結果の反映時に、探索の世代、内容のリビジョン、W、符号化したバイト列とモードを照合する。探索中の読み取り失敗はその回を終了し、例外を伝える。タブ閉鎖では `FileActions` がグリッドの Esc と同じ中断処理を呼び、その後でセッションを閉じる。

`GridSearch` は描画時に現在のヒットを照合し、その他のヒットの範囲を論理行、内容のリビジョン、バイト列の同一性、W で1行分キャッシュする。描画での読み取り失敗は不一致として扱い、[HexGrid](../src/main/java/jp/hexcel/ui/grid/HexGrid.java) にはセルごとに現在のヒット、その他のヒット、不一致のいずれかを返す。クエリ更新で符号化したバイト列またはモードが変わると、現在のヒット、キャッシュ、探索の順に無効化する。同じモードで同じバイト列になる更新ではクエリの表示文字列だけを更新する。文字コード変更時は文字列モードのクエリを符号化し直す。W の変更では探索を中断してから現在のヒットを消す。行の挿入・削除では現在のヒットとキャッシュを無効化してから探索を中断する。Esc は未確定入力を取り消して探索を中断し、クエリと確定済みのヒットを保つ。

背景の順は入力中、選択、空き、現在のヒット、その他のヒット、変更済み、FF。`00` の Hex は灰色の文字のまま。

## ファイルごとのタブ

[#9](https://github.com/hk-pG/hexcel/issues/9) のタブは、表示順の1枚が1つの [EditSession](../src/main/java/jp/hexcel/core/edit/EditSession.java)、[HexGrid](../src/main/java/jp/hexcel/ui/grid/HexGrid.java)、スクロールペインである。切り替えは部品を作り直さない。カーソル、矩形、縦横のスクロール、検索、Undo はそのタブに残る。W と文字コードは表示設定で、バイト列も履歴も変えない。ファイルを開く最初のタブは 80 と MS932、その次のタブは開いた時点のタブの W と文字コードを引き継ぐ。引数なしで起動すると、タブのない空のウィンドウになる。

[DocumentTabs](../src/main/java/jp/hexcel/ui/DocumentTabs.java) は `JTabbedPane`、表示順、選択中の文書、見出しと閉じるボタンを管理する。[OpenDocument](../src/main/java/jp/hexcel/ui/OpenDocument.java) はセッション、グリッド、スクロールペイン、名前とレイアウトの項目を保持する。`DocumentTabs` はタブペインに選択リスナーを登録し、挿入・除去中の選択イベントを抑える。選択が別の文書に移ると、離脱するグリッドの未確定の Hex 1桁と変換中の文字を取り消してから、新しい選択を `MainWindow` に通知する。[MainWindowDisplay](../src/main/java/jp/hexcel/ui/MainWindowDisplay.java) は `MainWindow` 経由で選択通知を受け、`WindowControls` に操作欄の反映を依頼する。ウィンドウタイトル、カーソル位置の状態欄、プレビューとメニューの有効状態を順に更新してから、`WindowControls` を通じて表示位置の復元を予約し、グリッドにフォーカスを要求する。編集・Undo や保存試行後は、通知されたセッションに対応するタブの見出しとツールチップを `DocumentTabs` 経由で更新する。対象が選択中のときはタイトル・状態欄・操作の有効状態も同期する。復元の実行と表示範囲が未確定な場合の保留は `GridViewState` が受け持つ。

[WindowControls](../src/main/java/jp/hexcel/ui/WindowControls.java) はウィンドウのレコード長、文字コード、プレビュー、検索欄・モード・ラベルを持ち、各部品の操作と検索欄の入力変更をリスナーで受け取る。操作や同期のたびに `MainWindow` から渡されたコールバックで現在のグリッドを取得する。選択反映中は `syncing` で文字コードと検索条件の書き戻し、検索モード変更時のフォーカス移動を抑える。レコード長の同期では欄の表示だけを更新し、折り返しは Enter で確定する。

[FileTabs](../src/main/java/jp/hexcel/ui/FileTabs.java) は開く要求を新規タブまたは既存タブの再選択に結び付ける。正規化した絶対パスを、表示順に各セッションの現在の `EditSession.file()` と照合する。最初に一致したタブを選ぶので、別名保存後は新しいパスが照合対象になる。一致しなければ新しいセッションを作り、[OpenDocumentFactory](../src/main/java/jp/hexcel/ui/OpenDocumentFactory.java) に文書の生成を依頼する。ファクトリーはグリッドを生成し、Ctrl+Tab の予約、グリッドと行見出しのドロップ登録、貼り付け通知、列名入力を結線する。その時点のフォントと表示設定を順に適用し、行と列の選択リスナーを付けてから、スクロールペインに行見出しを付けて現在のテーマで着色する。編集通知と選択リスナーは `MainWindowDisplay` の更新処理を呼び出す。

[AppMenus](../src/main/java/jp/hexcel/ui/AppMenus.java) はメニューバーと項目を組み立て、アクセラレーターと有効状態を設定する。`MainWindow` と `MainWindowFiles` が登録した操作を呼び出す。タブ・セルの選択変更時や編集メニューを開くときに現在の選択を反映し、タブがないときは文書操作を、論理セルの選択がないときはレコード削除を無効にする。

[MainWindowKeys](../src/main/java/jp/hexcel/ui/MainWindowKeys.java) はウィンドウとタブへのキー登録、Ctrl+Tab の予約、OS のメニュー修飾キーの取得を担当する。Ctrl+Tab は右、Ctrl+Shift+Tab は左へ、表示順の端で巡回する。タブが1枚なら同じタブにとどまり、未確定入力を保つ。F3、Shift+F3、Esc は表示中のタブだけが受け取る。開く、保存、コピー、貼り付け、Undo、閉じるは OS のメニュー修飾キーに付ける。行操作のキーはメニューと同じ項目を実行し、項目の有効状態を参照する。行操作のアクセラレーターと補助ショートカットは共通の判定で入力欄を優先する。

未保存のタブを閉じるときは保存、破棄、キャンセルを選ぶ。保存に失敗したときとキャンセルしたときは、そのタブと履歴を残す。置換成立後にファイルを開けず保存エラーになった場合も、タブは開いたままにする。保存できたときと破棄したときは、そのタブだけを閉じる。ウィンドウを閉じるときは、選択中のタブから同じ確認を繰り返し、キャンセルか保存失敗で残りのタブを残す。見出しの閉じるボタンから依頼を受けた `FileActions` が閉鎖の可否を判断する。閉じると決まったら `DocumentTabs` がタブを外し、`FileActions` が未確定入力と検索を中断してセッションを解放する。その後、選択外のタブを閉じた場合は選択中の文書を維持し、選択中のタブを閉じた場合は同じ位置のタブ（末尾なら左隣）を選び、`MainWindow` に選択を通知する。[AppDialogs](../src/main/java/jp/hexcel/ui/AppDialogs.java) は OS の開く・別名保存ダイアログ、ファイル操作の確認、一般通知を提供する。ファイル操作・レイアウト・表示設定の Swing ダイアログには同じ親ウィンドウを渡す。ヘッドレステストは必要なダイアログを差し替え、本番の `MainWindow` を使う。

## レイアウト（名前付き範囲とレコード長）

レコード内の連続するバイトを1つの項目とし、グリッドとTSV出力で同じ定義を使う。たとえば幅8の4〜6列目なら、画面は「開始列4・長さ3」、内部は `start=3, length=3`。複数行を選んでも行ごとに項目は作らない。範囲の設定はタブごとに独立し、データのバイト列・未保存マーク・編集履歴に触れない。

[GridColumnHeader](../src/main/java/jp/hexcel/ui/grid/GridColumnHeader.java) は列番号を1バイトごとに残し、範囲名をその下にまとめて表示する。名前の長さでセル幅は変えない。選択した範囲の位置・バイト長・名前はグリッド下にも表示する。見出しにマウスを乗せなくても長い日本語名を読めて、文字列を選択できる。旧形式の列名はその位置の目印に限る。明示した範囲と重なった場合は範囲を優先し、元の目印は別に保持する。

[LayoutStore](../src/main/java/jp/hexcel/core/layout/LayoutStore.java) は保存先と原子的な書き込みを受け持つ。[LayoutPropertiesReader](../src/main/java/jp/hexcel/core/layout/LayoutPropertiesReader.java) が設定ファイルの読込、版と件数の検査、部分回復を行う。[LayoutEntryProperties](../src/main/java/jp/hexcel/core/layout/LayoutEntryProperties.java) はレイアウト1件を復元し、[LayoutProperties](../src/main/java/jp/hexcel/core/layout/LayoutProperties.java) が出力用のプロパティを組み立てる。[LayoutFieldProperties](../src/main/java/jp/hexcel/core/layout/LayoutFieldProperties.java) は項目定義の読み書きを担う。

[SavedLayout](../src/main/java/jp/hexcel/core/layout/SavedLayout.java) は照合キー（ファイル名）、レコード長、旧列名の目印、名前付き範囲を持つ。[LayoutField](../src/main/java/jp/hexcel/core/layout/LayoutField.java) は項目名・開始位置・バイト長に加えて、出力時の型と桁数を持つ。`LayoutField.validateRanges` は開始位置順に並べ、幅からはみ出す範囲や重複するバイトを拒否する。離れた範囲に同じ名前を使えるため、名前ではなく位置で編集対象を決める。TSVの見出しが「レコード番号」「行種別」や別の項目と重複するときは、出力時だけ ` (2)` などの重複しない連番を付ける。レイアウトの名前は変えない。

読込結果は [LayoutLoad](../src/main/java/jp/hexcel/core/layout/LayoutLoad.java) で、復元できたレイアウトと、使えなかった項目やファイルの理由（日本語）を持つ。読込は例外を投げず、読めない設定では理由を返して、呼び出し側が既存の表示設定を使う。

### レイアウト項目の TSV 出力

[LayoutExport](../src/main/java/jp/hexcel/core/layout/LayoutExport.java) は、保存済みレイアウトの出力項目に従って、編集後の論理バイト列を UTF-8 の TSV に書き出す。1行目は「レコード番号」「行種別」、選択した項目名の順。各レコードは同じ番号の2行で、行種別は値の行が「文字」、同じ項目のバイトを大文字2桁の Hex で並べた行が「HEX」になる。レイアウトの保存形式は変えず、v2でも「行種別」という項目名を引き続き読み込める。値の行では、`TEXT` を現在の文字コードで厳密に復号し、`PACKED` をパック十進数として復号する。復号できない値は `[INVALID_TEXT]` または `[INVALID_PACKED]`、レコードの末尾で項目が欠けるときは `[TRUNCATED]` を書き、それぞれの件数を結果として返す。`HEX` の値の行は空欄で、バイトは続く Hex の行に出る。復号は [FieldDecoder](../src/main/java/jp/hexcel/core/layout/FieldDecoder.java) が行い、文字・数字・符号・パディングのどれかが不正なら失敗として扱う。タブ、改行、`\`、制御文字はエスケープする。

書き出しは同じディレクトリの一時ファイルに行い、書き終えてから出力先を原子的に置き換える。出力先が既存の通常ファイルなら、その権限を引き継ぐ。開いているファイルやレイアウト設定ファイルと同じ出力先は拒否し、この確認は置き換えの直前にもう一度行う。失敗や中断のときは一時ファイルを消し、以前の出力先を保つ。

### 保存形式と互換性

`~/.hexcel/layouts.properties` は UTF-8 の Java Properties 形式。`version` は形式の版、`layout.count` は件数。`layout.N.key` は照合するファイル名（拡張子・大小文字を含む完全一致）、`layout.N.width` はレコード長（1〜16384 バイト）。内容・絶対パス・文字コード・検索条件は保存しない。

| 形式 | 読み込み時の扱い |
| --- | --- |
| v1 | レコード長と `layout.N.name.<column>` の目印を復元する。位置は0始まり。範囲はなく、次の目印やレコード末尾から長さを推定しない。 |
| v2 | 目印に加え、`layout.N.field.count` 件の `layout.N.field.I.*` を型付きの範囲として引き継ぐ。 |
| v3 | 目印とは別に、`layout.N.range.count` 件の `layout.N.range.I.*` に範囲を開始位置順に保存する。 |

v2の項目とv3の範囲はどちらも `name`、`start`（0始まり）、`length`（バイト）、`type`（`TEXT`・`PACKED`・`HEX`）、`digits`（桁数）、`scale`（小数桁数）を保持する。パック十進数以外の `digits` と `scale` は0。読込・適用だけでは旧設定を書き換えない。「レイアウトを保存」で初めて旧設定のバックアップを同じディレクトリに作り、全レイアウトをキー順にv3で保存する。[旧設定の確認手順](manual-testing.ja.md#旧設定の移行)

読込では通し番号順に検査し、同じレイアウトキーは最初に復元できたものを採用する。不正な列名プロパティを除外し、同じ列位置に解釈できるプロパティは辞書順で最初の有効値を採用する。不正な幅や出力項目があるレイアウトは除外し、他の有効なレイアウトを復元する。読込対象は最大10,000件とし、警告は最初の200件と省略通知までを返す。読込不能・未対応の版などは警告を返し、既存の表示設定でファイルを開ける。既存設定に読込時の警告があれば上書きを拒む。保存は同じディレクトリの一時ファイルを書き終えてから原子的に置き換え、失敗時は一時ファイルを消して既存設定を保つ。

「レイアウトを保存」は現在のファイル名・レコード長・旧列名の目印・名前付き範囲を設定に保存し、データの保存とは独立する。ファイル名のないサンプルはファイル名が確定してから保存できる。同じキーは上書きを確認する。別名保存だけでレイアウトを複製しない。**新規タブ**でファイルを開くとき一致する設定を継承や既定より優先し、メニュー・起動時パス・DnDで同じ判断を使う。一致しなければ既存の開き方に従い、すでに開いているタブの再選択は作業中の設定を保つ。「保存済みレイアウト」の検索付きプルダウン（保存時ファイル名の部分一致、大小文字を区別しない）から現在のタブへ適用するとレコード長・旧列名の目印・名前付き範囲が一緒に切り替わり、適用先の名前が違ってもよい。適用だけでは保存や自動適用の紐づけを変えない。

[LayoutDialogs](../src/main/java/jp/hexcel/ui/LayoutDialogs.java) が項目の編集、保存済みの同名キーへの上書き確認、検索付き候補の選択を受け持つ。[SavedLayoutActions](../src/main/java/jp/hexcel/ui/SavedLayoutActions.java) が保存時のスナップショットと上書き判断、読込時の警告、手動選択と自動照合を受け持つ。メニューからの保存と手動適用には `MainWindow` が操作開始時の文書を渡す。

新規タブを開くときは、`FileTabs` が `DocumentTabs.add` を呼ぶ。選択通知を受けた `MainWindowDisplay` が新規タブの操作欄・タイトル・状態欄・操作の有効状態を更新し、グリッドにフォーカスを要求する。その後、`FileTabs` は `SavedLayoutActions` に自動適用を依頼する。

[NamedRangeActions](../src/main/java/jp/hexcel/ui/NamedRangeActions.java) は、1セルならそのセルを含む範囲、複数列なら完全一致する範囲を編集対象にする。部分的に重なる範囲の追加は拒否する。レイアウトの適用と編集のどちらも `OpenDocument.setFields` でタブと見出しの範囲を同期する。折り返しは既存の `WrapLayout` の経路を使い、可能なら選択中の論理バイト位置を保持する。

## ドラッグ＆ドロップで開く

[#52](https://github.com/hk-pG/hexcel/issues/52) のドロップは、[FileDrop.install](../src/main/java/jp/hexcel/ui/FileDrop.java) が画面のある環境でコピー専用の DropTarget を登録する。登録先の `FileDropListener` はドラッグ進入時と移動時に同じファイル型判定を使い、`DataFlavor.javaFileListFlavor` の転送から OS 順の `Path` 一覧を作る。転送の成否を `dropComplete` に伝えてから、成功した空でない一覧を EDT の受け手に渡す。EDT 外では `SwingUtilities.invokeLater` を使う。

[DroppedFiles](../src/main/java/jp/hexcel/ui/DroppedFiles.java) は一覧の項目ごとに `FileTabs.openPath` を呼ぶ。ネイティブ DnD を持たないヘッドレステストは `MainWindowFiles.openDropped` を呼ぶ。全バイトは先読みしない。

通常ファイルだけを開く。フォルダー、存在しないパス、読み込みに失敗した項目は飛ばし、名前と理由をまとめて1回通知する。すべて失敗したときは現在のタブを変えない。新規ファイルは1件ずつタブになり、既存パスは `openPath` が既存タブを選ぶので、カーソル、選択、未保存の編集、履歴はそのまま残る。ドロップは開く操作だけで、移動・削除やグリッドへのバイト貼り付けには使わない。タブ領域と各グリッド、タブがないときの中央領域に DropTarget を付け、ヘッドレスでは作らない。

## 変更を確かめる場所

グリッドの単体テストは `jp.hexcel.ui.grid` に置く。ウィンドウとの結合テストは `jp.hexcel.ui` に置き、論理位置や描画寸法などの観測にはテスト専用の [GridTestAccess](../src/test/java/jp/hexcel/ui/grid/GridTestAccess.java) を使う。

| 何を変えたか | 出発点となるテスト |
|---|---|
| 入力の確定・履歴・変更状態 | [EditSessionTest](../src/test/java/jp/hexcel/core/edit/EditSessionTest.java)。操作ごとに単純な参照モデルの全バイトと照合する。 |
| 保存・失敗・保存後の基準 | [SaveTest](../src/test/java/jp/hexcel/core/edit/SaveTest.java)。書き込みと置換の失敗を注入し、元ファイルをバイト比較する。 |
| 位置・折り返し・行高の上限 | [LayoutTest](../src/test/java/jp/hexcel/core/LayoutTest.java)。巨大ファイルを作らず、境界の前後を試せる。 |
| キー、選択、描画、Undo後の移動 | [HexGridTest](../src/test/java/jp/hexcel/ui/grid/HexGridTest.java)。EDT上の実際のJTableで、選択したセルと編集対象を照合する。 |
| 文字の区切りと IME 上書き | [RecordTextTest](../src/test/java/jp/hexcel/core/RecordTextTest.java) と [EditSessionTest](../src/test/java/jp/hexcel/core/edit/EditSessionTest.java)。表示・確定・取消は HexGridTest。 |
| 検索の境界・中断・色 | [RecordSearchTest](../src/test/java/jp/hexcel/core/search/RecordSearchTest.java) と [HexGridTest](../src/test/java/jp/hexcel/ui/grid/HexGridTest.java)。全件リストを作らず、表示中の行だけを塗る。 |
| タブの位置・履歴・閉じる | [HexcelAppTest](../src/test/java/jp/hexcel/ui/HexcelAppTest.java)。表示順の Ctrl+Tab、同じパス、保存失敗とキャンセルをヘッドレスで確認する。 |
| ドロップの一覧処理・失敗のまとめ | [FileDropTest](../src/test/java/jp/hexcel/ui/FileDropTest.java) と [HexcelAppTest](../src/test/java/jp/hexcel/ui/HexcelAppTest.java)。ファイル一覧以外を読まないこと、OS順と最終選択、既存タブの編集・履歴、失敗の1回通知を確認する。 |
| レイアウトの保存・照合・再適用 | [LayoutStoreTest](../src/test/java/jp/hexcel/core/layout/LayoutStoreTest.java)（形式バージョン・Unicode・検証・破損・原子置換失敗・照合）、[HexGridLayoutTest](../src/test/java/jp/hexcel/ui/grid/HexGridLayoutTest.java)（列名・省略・縮小/再拡大・非破壊）、[LayoutHexcelAppTest](../src/test/java/jp/hexcel/ui/LayoutHexcelAppTest.java)（保存・再起動・自動適用・検索付き適用・上書き取消・既存タブ再選択・書き込み失敗・データ不変）。 |
| 大量貼り付け等の非機能試験（任意実行） | `mvn -o -Pnonfunctional test` で [TsvPasteMemoryCheck](../src/test/java/jp/hexcel/nonfunctional/TsvPasteMemoryCheck.java) を実行する。先頭 `GG` + 後続 4列×45万行の合成 TSV を `-Xmx96m` の別 JVM（Java 21 以降）で `EditSession.paste` に渡し、1行1列エラー・編集内容と履歴の保持・実行時間（`target/nonfunctional/tsv-paste-memory.txt`）を記録する。`*Test` 規約外のクラス名のため、通常の `mvn -o test` には混入しない。 |

オフラインのビルド手順とレビュー用サンプルは[README](../README.md)を参照する。画面の変更は、操作手順と期待する結果を添えてmacOSでレビューし、節目に業務用Windowsで確認する。IME・表計算ソフト・保存ダイアログの実機結果は、自動テストの結果と分けて記録する。
