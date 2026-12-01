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

現在のコマンドは1バイト分のrecordで、差分と履歴はメモリ内にある。行挿入を扱う [#5](https://github.com/hk-pG/record-hex-editor/issues/5) では、後続バイトの位置移動と値変更を区別する必要がある。保存を扱う [#6](https://github.com/hk-pG/record-hex-editor/issues/6) では、保存成功後に比較基準を更新し、それ以前の操作にもUndoできるようにする。履歴の退避形式や挿入を表すデータ構造は担当Issueで選べる。採用した理由と保証する動作を実装とテストに残す。

## 変更を確かめる場所

| 何を変えたか | 出発点となるテスト |
|---|---|
| 入力の確定・履歴・変更状態 | [EditSessionTest](../src/test/java/jp/recordhex/core/EditSessionTest.java)。操作ごとに単純な参照モデルの全バイトと照合する。 |
| 位置・折り返し・行高の上限 | [LayoutTest](../src/test/java/jp/recordhex/core/LayoutTest.java)。巨大ファイルを作らず、境界の前後を試せる。 |
| キー、選択、描画、Undo後の移動 | [HexGridTest](../src/test/java/jp/recordhex/ui/HexGridTest.java)。EDT上の実際のJTableで、選択したセルと編集対象を照合する。 |

オフラインのビルド手順とレビュー用サンプルは[README](../README.md)を参照する。画面の変更は、操作手順と期待する結果を添えてmacOSでレビューし、節目に業務用Windowsで確認する。IME・表計算ソフト・保存ダイアログの実機結果は、自動テストの結果と分けて記録する。
