# Hexcel

Hexcel は Java 21 と Swing で書かれた、クロスプラットフォームのバイナリエディタです。実行時は JDK の標準ライブラリだけを使います。1 バイトを 1 セルに表示し、固定長レコードに合わせて行幅を設定できます。矩形範囲を TSV で表計算ソフトとやり取りでき、UTF-8 と MS932 の文字プレビューにも対応します。

## ダウンロードと起動

[GitHub Releases](https://github.com/hk-pG/record-hex-editor/releases) から配布ファイルを入手できます。

- **Windows x64**　`Hexcel-<version>-windows-x64.zip` をすべて展開し、`Hexcel` フォルダー内の `Hexcel.exe` を起動します。Java ランタイムは同梱されています。展開したフォルダーごと保管してください。
- **macOS・Linux・Windows**　Java 21 以降が使えるデスクトップ環境で、`java -jar Hexcel-<version>.jar` を実行します。

### Windows 用 app-image をオフラインで作成する

Windows にソース一式を用意し、JDK 21 以降の `bin` を `PATH` に追加します
（`java`、`javac`、`jar`、`jpackage` が必要です）。リポジトリ直下で実行します。

```bat
.\build-app-image.bat
```

`dist-app\Hexcel\Hexcel.exe` を起動し、`dist-app\Hexcel` フォルダーごと保管してください。
ビルドに使った JDK のアーキテクチャ向けの Java ランタイムが同梱されます。
ビルドに Maven、インターネット接続、サードパーティライブラリは不要です。
再ビルドでは既存のイメージを置き換えるため、先に Hexcel を閉じてください。

## リリース手順

PR または手動実行で Release ワークフローが両方の配布ファイルをビルドします。成果物は Actions から取得できます。公開時は対象コミットに `pom.xml` のバージョンと一致する `v<version>` タグを付けて push します。バージョンが `0.1.1` の場合は `v0.1.1` です。テストとパッケージングが成功すると、両方の成果物を GitHub Releases に公開します。

ビルド手順と詳しい使い方は [英語版 README](README.md) を参照してください。
