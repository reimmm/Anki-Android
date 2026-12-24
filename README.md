# AnkiDroid AA (`com.ichi2.anki.autoadvance`) — APK Download

> [!NOTE]
> Assisted-by: Antigravity

公式安定版 **AnkiDroid `v2.25.3`** をベースに、Auto Advance（自動進行）・音声再生・効果音・BGM 連続ダッキング・Tasker 外部連携・**Kiosk モード（任意 QR ロック／解除 & 学習カード数に応じた自由時間）**・**ステルス学習 & デジタルアシスタント**・**ロック画面 AOD 風学習モード（`aa.13` デザイン＋音声タグ除去・イヤホン限定音声）**・**役割別 6 グループ `AnkiDroid AA` 統合メニューハブ** を追加したカスタムビルド **AnkiDroid AA** の APK 配布ブランチです。

## ダウンロード

- **GitHub Releases（推奨）**: [`v2.25.3-aa.16`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.16)
- **このブランチの最新 APK**: [`AnkiDroid-AA-arm64-v8a.apk`](./AnkiDroid-AA-arm64-v8a.apk)

| 項目 | 値 |
| :--- | :--- |
| ファイル名 | `AnkiDroid-AA-arm64-v8a.apk` |
| アプリ名 / パッケージ名 | `AnkiDroid AA` / `com.ichi2.anki.autoadvance`（公式版と共存可） |
| ベース / バージョン | `v2.25.3`（`versionName = 2.25.3-aa.16` / `versionCode = 322503316`） |
| ソースコミット | [`410272e411`](https://github.com/reimmm/Anki-Android/commit/410272e411)（[`stable/v2.25.3-auto-advance`](https://github.com/reimmm/Anki-Android/tree/stable/v2.25.3-auto-advance)） |
| 対応 ABI / SDK | `arm64-v8a`（Android 7.0 `minSdk 24` 〜 Android 16 `targetSdk 36`） |
| サイズ | `42,050,112 bytes`（約 40.1 MB） |
| SHA-256 | `279b3095edd229d3755feac93a4a0c84d54cd80a79b6bbd06b20e679a605ba39` |

---

## 主な追加機能・修正ハイライト

1. **aa.16 ロック画面 AOD の低リフレッシュレート最適化**: AOD 画面表示中のみ `display.supportedModes` から**同一解像度で最小リフレッシュレート**のモードを `window.attributes.preferredDisplayModeId` に設定（高リフレッシュレート張り付き防止）。API 35+ では `setFrameRateBoostOnTouchEnabled(false)` / `setFrameRatePowerSavingsBalanced(true)` / `REQUESTED_FRAME_RATE_CATEGORY_LOW` を併用します（※OS 純正 Doze 1Hz 固定とは異なり通常表示範囲の省電力化）。
2. **aa.15 AOD カードデザイン復元 & 役割別 6 グループ統合メニュー再編**:
   - **AOD 表示デザインを `aa.13` へ復元**: 片面専用モード・中央揃え/細字 CSS・`hr#answer` 非表示・`表`/`裏` 表示を撤廃し、元の通常カード配置（`padding: 8px 6px`）・両面表示・ヘッダー表示に戻しました。
   - **維持した AOD 機能**: AOD 中のみの音声・動画タグ／再生ボタン／`[sound:...]`／`[anki:play:...]` 非表示、およびグローバル設定に関わらないイヤホン接続限定音声ガードはそのまま維持しています。
   - **役割別 6 グループ `AnkiDroid AA` 統合ハブ＆共通 UI**: 共通ビルダー `AaDialogUi` で全 7 ダイアログの見た目を統一し、2 見出し・6 グループ構成に再整理（学習カスタマイズ：`画面・AOD・擬装` / `音声・イヤホン安全`（`Good` ミュート・BGM ダッキング同期） / `操作・自動進行・起動`、習慣化・端末管理：`学習ナッジ・リマインダー` / `Kiosk モード（QR ロック）` / `権限・アプリ更新`（ユーザー補助・Device Owner・自己更新を一元化））。
3. **aa.14 AOD 専用片面カード・音声タグ除去・イヤホン限定音声・統合メニュー整理**:
   - **AOD 中の片面専用表示**（※`aa.15` で `aa.13` デザインへ復元）。
   - **AOD 中の音声・動画タグ除去**: `.replay-button` / `.soundLink` / `playsound:` / `<audio>` / `<video>` / `[sound:...]` / `[anki:play:...]` を画面表示から除去（`CardMediaPlayer` の音声タグは維持し、イヤホン接続時は再生可能）。
   - **AOD 中のイヤホン限定音声ガード強制**: グローバル設定（`btAudioOnlyEnabled`）が OFF でも、AOD 表示中は BT／有線イヤホン接続時のみ音声・効果音・Auto Advance 開始を許可し、スピーカー出力を完全にブロック。
   - **`AnkiDroid AA` 統合メニューハブ**: オーバーフローメニュー（`⋮`）の追加項目を `AnkiDroid AA` 1 件に統合（※`aa.15` で 6 グループへ再編）。
4. **aa.13 ロック画面 AOD 風学習モード（8BitDo & クイック設定タイル対応）**: ロック解除なしで純黒 `#000000` OLED の AOD 風学習画面をロック画面上に直接表示。**クイック設定タイル「Anki AOD」**・**登録済み 8BitDo キー**・**デジタルアシスタント** のいずれからも呼び出し可能で、8BitDo の全キーバインド・端末音量＋／－マッピング・月（解答表示／Again）・惑星（時計擬装切替）・太陽（解答表示／Good）アイコン・60秒焼き付き防止シフト・画面オフ時の自動終了に対応（背後に `DeckPicker` を積まないため安全）。
5. **aa.12 画面ロック／アプリ切替時の AA 自動 OFF & AOD 時計の天体回答アイコン**: 画面ロック（`ACTION_SCREEN_OFF`）や他アプリへの切替（`onStop`、画面回転や設定/アシスタントの透過表示は維持）で Auto Advance を自動 OFF＆音声停止。Boss-Key の AOD 風時計下部に控えめなモノクロの **月（解答表示／Again）・環付き惑星（装飾）・太陽（解答表示／Good）** を追加。
6. **aa.11 監査修正（ステルス学習・アシスタント安定化）**: ロック画面からのアシスタント起動（`onLaunchVoiceAssistFromKeyguard`）、`onPrepareShow` での UI 無効化（API 26+）、`RecognitionService` の `DEFAULT` カテゴリ追加、透過 `StealthAssistActivity` 起動時の学習中判定修正と旧学習画面での pause 中 AA 切替遅延、持ち上げロック時の画面フラッシュ解消、設定変更の即時反映・オーバーレイ破棄、`VOLUME_CHANGED_ACTION` 音量上限監視、手動メディア再生の `MediaSession` 同期、BT 未接続時の再再生ガード、旧学習画面 `buryCard()` デッドマン競合修正。
7. **aa.10 ステルス学習 & デジタルアシスタント**: 3段階 Auto Advance（デッドマン→通常→OFF）＋無応答自動 Undo、左右ステレオ耳サイン（片耳固定可）、デジタルアシスタント起動、オープンイヤー安全ガード、メガネ取り外し停止専用 MediaSession、OLED ブラックアウト＋本体音量キー割当、伏せ置きステルス＆擬装スクリーン（時計／電卓）。
8. **Kiosk モード（任意 QR ロック／解除 & 学習カード数に応じた自由時間）**:
   - ADB の Device Owner 権限を用いて端末で AnkiDroid AA のみを起動する専用 Kiosk モードを搭載（音量ボタン・電源ボタンはロック中もそのまま使用可能）。
   - 任意の QR コードをスキャンして鍵として登録し、同じ QR コードでロック／解除（オフライン内蔵カメラ QR スキャナー）。
   - 学習カード数に応じて他アプリを使える自由時間を獲得（**QR ロック開始時に必要カード数と自由時間の分数を毎回指定可能**、ロック中は変更不可。初期デフォルトは **100問 = 10分**、`gradle.properties` でも変更可能）。**他端末（PC / iOS / Web 等）で学習して AnkiWeb Sync した分も `revlog` から自動反映**され、QR 解除／再ロック時の自由時間・カード端数進捗の保持、手動リスケジュール除外、Undo／再同期の二重付与防止、端末時計巻き戻し防止に対応。
   - Device Owner 初期設定コマンド（1回のみ）：
     ```bash
     adb shell dpm set-device-owner com.ichi2.anki.autoadvance/com.ichi2.anki.kiosk.KioskDeviceAdminReceiver
     ```
9. **「Android 画面をロック」ショートカット（音声・自動進行停止連動）**:
   - `設定 > コントロール > その他 > Android 画面をロック` からキーボードキー・タップ／ジェスチャー・ゲームパッド・アプリバーに割り当て可能。実行時に再生中の音声・TTS と Auto Advance を即時停止して画面をロック。
   - ユーザー補助サービス（`KioskAccessibilityService`）を有効にすることで、Android 9+ で**指紋認証・顔認証・Extend Unlock を維持したままロック**可能（無効時は DevicePolicyManager へフォールバック）。
   - **登録済みコントローラーの指定キーによるロック画面起動**（Auto Advance ボタンと兼任可）および **Device Owner 権限を使った GitHub / ローカル APK 自己アップデート機能** を `AnkiDroid AA` > 権限・アプリ更新に搭載。
10. **学習ナッジ（解除時／アプリ起動時オーバーレイ & 放置リマインダー）**: 強制力のないオーバーレイ形式の復習ナッジと放置リマインダー通知を搭載（残数 0 枚時は発動せず）。
11. **Auto Advance タイマー・状態遷移の競合バグ修正（新旧学習画面両対応）**: Undo / Redo / Bury / Suspend / Delete / 解答表示時に古いタイマーや前カードの遅延メディア完了通知が残って勝手に進行する不具合を解消。音声自動再生が OFF の場合に `waitForAudio` でタイマーが停止してしまう問題を修正。
12. **メディア再再生連動 & 「回答のメディアを再再生」アクション追加**: メディア再再生時に Auto Advance タイマーをリセット（`waitForAudio` 有効時は再再生完了後に再スケジュール）。裏面表示中に裏面メディアのみを聞き直せるコントロール **「回答のメディアを再再生（`Replay answer media`）」** を追加。Auto Advance を OFF にした瞬間に再生中のカード音声・TTS を即時停止。
13. **ソフトマリンバ効果音フィードバック & Good ミュート設定**: 新学習画面で `Again` / `Hard` / `Good` / `Easy` 回答時および `Auto Advance ON/OFF` 切替時に低遅延チャイムを再生（メディア音量連動）。`設定 > 学習画面 > Good の効果音を鳴らさない` または `AnkiDroid AA > 音声・イヤホン安全` で `Good` 回答時のみ無音化可能。
14. **Tasker 等の外部連携用 Broadcast Intent**: 学習画面を開いている間のみ応答するトグル用 Broadcast（Action: `com.ichi2.anki.TOGGLE_AUTO_ADVANCE`, Package: `com.ichi2.anki.autoadvance`, Target: `Broadcast Receiver`）を搭載。
15. **学習中・プレビュー中の BGM 連続ダッキング & 公式版共存対応**: `設定 > 復習 > 学習中は背景音楽の音量を下げ続ける` または `AnkiDroid AA > 音声・イヤホン安全`（デフォルト ON）により音量のポンピング現象を防止。`CardContentProvider` の Authority / Permission を `BuildConfig.APPLICATION_ID` ベースに動的化し、公式版 AnkiDroid（`com.ichi2.anki`）と競合なく同居可能。

---

## 公式版（Upstream `v2.25.3`）からの全差分・詳細ドキュメント

- **公式差分ドキュメント**: [`docs/CUSTOM_CHANGES.md` (`stable/v2.25.3-auto-advance`)](https://github.com/reimmm/Anki-Android/blob/stable/v2.25.3-auto-advance/docs/CUSTOM_CHANGES.md)
- **GitHub コード差分比較**: [`d9bf072f81...stable/v2.25.3-auto-advance`](https://github.com/reimmm/Anki-Android/compare/d9bf072f81...stable/v2.25.3-auto-advance)
