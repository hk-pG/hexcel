# 開発時の入口

担当Issueの前提と完了条件を確認してから、[初版の仕様](docs/design.md)と[現行実装の責務・拡張例](docs/architecture.md)を参照する。開発順とGUIレビューの節目は[親Issue #1](https://github.com/hk-pG/record-hex-editor/issues/1)で追う。

- Java 21、Swing、標準API。実行時依存はJDKのみ。JUnit Jupiter 5.14.1はtestスコープ。ビルドとテストはリポジトリ直下で `mvn -o test` / `mvn -o package`。IDEやMCPから独立した同一の検証経路を保つ。
- 論理バイト位置はlong。バイトとレコード行・列の変換はWrapLayoutが担当する。RowWindowはJTableの行と論理行だけを対応付ける。UIで行番号と幅を掛け直さない。LayoutTestで境界、HexGridTestで実際に編集されるバイトを検証する。
- 実装後は `scripts/health-check.sh`（Windows は `scripts/health-check.ps1`）を実行し、要約に異常がないことを確認してから報告・PR作成する。普段の検証は `mvn -o test` / `mvn -o package` を使う。
- 読み取り元のByteSourceと編集後の値を分離する。UIから編集するときはEditSessionに意図を渡す。データ変更・Undo・RedoはEditCommandを通す。確定前の半バイトはUIの一時状態で、移動やフォーカス離脱で消える。
- EditSessionがGUI以外の部品を組み立てる。クリップボードは注入する。ヘッドレステストはローカルClipboardと同じ本番のEditSessionを使う。JTableのテストはEDTで実行する。
- 操作レビューはREADMEの短い再現手順とサンプルを使う。合意した操作の変更には、それを観察できるテストを添える。通常はmacOS、節目にWindowsでIME・Excel・保存ダイアログを実機確認する。
- 次の機能を加える際も、保存前後の履歴と変更マークの意味を保つ。行挿入で位置がずれただけの既存バイトは変更済みにしない。保存は同じディレクトリに書き終えてから原子的に置換し、失敗時に元ファイルとセッションを保持する。
