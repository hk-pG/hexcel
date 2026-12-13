# Hexcel 紹介ページ

[Workers Static Assets](https://developers.cloudflare.com/workers/static-assets/) で [site](../site/) 内のファイルを配信します。画面と動画は Hexcel 0.3.0 で架空の注文データを開いたものです。UI が変わったときは必要に応じて差し替えます。

## 共通アイコン

[サイトのロゴ](../site/logo.svg) が原本です。変更後は Inkscape と ImageMagick を使える環境で `bash scripts/export-icons.sh` を実行し、`src/main/resources/icons/` の PNG と Windows 用の `config/hexcel.ico` を一緒にコミットします。通常のビルドには生成済みの画像を使います。

## GitHub との接続

[wrangler.jsonc](../wrangler.jsonc) と site を main に取り込んでから、Cloudflare の Workers & Pages で「アプリケーションを作成する」を選び、GitHub の hk-pG/hexcel を接続します。

| 設定 | 値 |
| --- | --- |
| プロジェクト名 | `hexcel`（Wrangler の name と一致させる） |
| 本番ブランチ | `main` |
| ルート | リポジトリ直下 |
| ビルドコマンド | 空欄 |
| デプロイコマンド | `npx wrangler deploy` |
| プレビュービルド | 任意。使用する場合は管理画面の既定コマンドを利用 |

Cloudflare の GitHub 連携が main の更新時にデプロイします。GitHub Actions に Cloudflare の認証情報を登録する必要はありません。初回デプロイ後は Workers の公開 URL でスクリーンショット、動画、両方の配布リンクを確認します。

## リリース連携

ページを開くと、ブラウザが GitHub の公開 API から最新の正式リリースを取得します。`vX.Y.Z` のタグと Windows ZIP・JAR の両方を確認できた場合に限り、版番号、リンク、起動コマンドをまとめて更新します。リリース時の再デプロイは不要です。

API の利用制限や通信障害、配布物の不足、JavaScript 無効時にも、各リンクから [GitHub Releases の最新版](https://github.com/hk-pG/hexcel/releases/latest) を開けます。その場合は起動例の `<version>` をダウンロードしたファイルのバージョンに置き換えます。

## ローカル確認

リポジトリ直下で `npx wrangler deploy --dry-run` を実行すると公開せずに構成を検証できます。`npx wrangler dev` で表示された URL を開いて動作を確認します。
