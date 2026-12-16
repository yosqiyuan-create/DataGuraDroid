# 署名キー（固定）

- ファイル: `signing/dataguradroid.keystore`（PKCS12、別名 `dataguradroid`）
- 合言葉: `signing/keystore.properties`（`storePassword` / `keyPassword` / `keyAlias`）
- 指紋 SHA-256: `E4:DD:23:AA:B9:83:A3:3C:46:1C:CD:07:F3:B4:32:C7:61:08:B6:4E:46:33:1A:BD:36:18:6D:BF:2D:C6:BA:F8`

**キーストアと合言葉はリポジトリ・ZIP・チャットに入れません**（`.gitignore` で除外）。
原本は Claude のプロジェクトファイル `DataGuraDroid/signing/` にあり、毎回同じ物を使います。
キーが変わると上書き更新ができず、入れ直すと端末の中のデータが消えます。消したり作り直したりしないでください。

GitHub Actions でビルドする時は、リポジトリの Secrets に次の2つを入れます（Actions がビルドの時だけ `signing/` に戻します）。

- `DATAGURA_KEYSTORE_B64`: キーストアを base64 にした文字列
- `DATAGURA_KS_PASS`: 合言葉
