# 開発時の入口

担当Issueの前提と完了条件を確認してから、[初版の仕様](docs/design.md)と[現行実装の責務・拡張例](docs/architecture.md)を参照する。開発順とGUIレビューの節目は[親Issue #1](https://github.com/hk-pG/record-hex-editor/issues/1)で追う。

- Java 21、Swing、標準API。実行時依存はJDKのみ。JUnit Jupiter 5.14.1はtestスコープ。ビルドとテストはリポジトリ直下で `mvn -o test` / `mvn -o package`。IDEやMCPから独立した同一の検証経路を保つ。
- Javaの書式は [共有フォーマッタープロファイル](config/eclipse-java-formatter.xml) に従う。Javaを変更したら `mvn -Pformat formatter:format` を実行し、`mvn -Pformat formatter:validate` で確認する。[Eclipse・オフライン利用の手順](CONTRIBUTING.md#javaの書式)も参照する。
- 論理バイト位置はlong。バイトとレコード行・列の変換はWrapLayoutが担当する。RowWindowはJTableの行と論理行だけを対応付ける。UIで行番号と幅を掛け直さない。LayoutTestで境界、HexGridTestで実際に編集されるバイトを検証する。
- 実装後は `scripts/health-check.sh`（Windows は `scripts/health-check.ps1`）を実行し、要約に異常がないことを確認してから報告・PR作成する。普段の検証は `mvn -o test` / `mvn -o package` を使う。
- 読み取り元のByteSourceと編集後の値を分離する。UIから編集するときはEditSessionに意図を渡す。データ変更・Undo・RedoはEditCommandを通す。確定前の半バイトはUIの一時状態で、移動やフォーカス離脱で消える。
- EditSessionがGUI以外の部品を組み立てる。クリップボードは注入する。ヘッドレステストはローカルClipboardと同じ本番のEditSessionを使う。JTableのテストはEDTで実行する。
- 操作レビューはREADMEの短い再現手順とサンプルを使う。合意した操作の変更には、それを観察できるテストを添える。通常はmacOS、節目にWindowsでIME・Excel・保存ダイアログを実機確認する。
- 次の機能を加える際も、保存前後の履歴と変更マークの意味を保つ。行挿入で位置がずれただけの既存バイトは変更済みにしない。保存は同じディレクトリに書き終えてから原子的に置換し、失敗時に元ファイルとセッションを保持する。
- 保存時の権限引き継ぎは POSIX `rwx` 9ビットのみを対象とし（ACL・所有者・拡張属性は引き継がない）、一時ファイルを書き終えた後・原子的置換前に設定して、置換前失敗時は一時ファイルを削除し元ファイルとセッションを保持する。非 POSIX 環境（Windows 等）ではモードを変更せず、POSIX／シンボリックリンク作成など環境依存のテストは `Assumptions`（`TestFileLinks.createOrSkip` 等）で前提がない環境だけスキップする（PR #27, #46, #57）。

ブランチの切り方、PRの粒度、マージ判断、実機レビューの進め方は[コントリビューションガイド](CONTRIBUTING.md)に従う。

## Code Review Rules

- 編集操作で一部のバイトだけが反映される場合、または失敗・値が同じ操作でRedoが消える場合を指摘する。複数セルでも1回の確定を1件のEditCommandとして取り消せることを確認する。
- 保存失敗で元ファイル・比較基準・履歴が失われる経路、および一時ファイルの既定モード（`0600`）のまま置き換える経路・権限設定と原子的置換の順序逆転・OS固有前提（非POSIXやリンク作成権限）なしのテスト失敗を指摘する。比較基準を更新できるのは一時ファイルを書き終えて置換が成功した後。行挿入で移動した既存バイトは変更色の対象から外す。
- 表示行と論理行の取り違え、longのバイト位置のintへの切り詰め、Wの境界越えで別のバイトを編集する経路を指摘する。再現条件にはW、位置、操作を含める。

## Hexcel の配布とリリース

- Hexcel は Java 21 と Swing で書かれたバイナリエディタ。アプリ本体の実行時依存は標準 JDK のみ。配布物と起動手順は [README](README.md#download-and-run) と [日本語 README](README_ja.md#ダウンロードと起動) に記載する。
- [Release ワークフロー](.github/workflows/release.yml) は PR と手動実行で `Hexcel-<version>.jar` と `Hexcel-<version>-windows-x64.zip` を生成する。公開前の確認には Actions の `Hexcel` 成果物を使う。JAR は Java 21 以降で `java -jar` から起動する。Windows x64 では ZIP 全体を展開し、同梱ランタイムがあるフォルダー内の `Hexcel.exe` を起動する。CI のパッケージ生成と Windows 実機での GUI 起動確認はそれぞれ記録する。
- 公開を依頼されたら、公開対象の `main` のコミットと `pom.xml` のバージョン、既存のタグ・リリースを確認する。そのコミットに `v<version>` タグを付けて push すると、テストとパッケージングの成功後に GitHub Releases へ自動公開される。公開後は対象バージョンと両方の添付ファイルを確認する。
