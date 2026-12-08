# AnkiDroid AA カスタム変更・公式差分まとめ (`stable/v2.25.3-auto-advance`)

> [!NOTE]
> Assisted-by: Antigravity

公式 Upstream（[`ankidroid/Anki-Android`](https://github.com/ankidroid/Anki-Android)）の安定版タグ **`v2.25.3` (`d9bf072f81`)** をベースに、ハンズフリー学習・Auto Advance（自動進行）・音声学習・Kiosk 専用端末化を追加したカスタムビルド（**AnkiDroid AA**）の全差分ドキュメントです。

- **Upstream 比較リンク**: [`d9bf072f81...stable/v2.25.3-auto-advance`](https://github.com/reimmm/Anki-Android/compare/d9bf072f81...stable/v2.25.3-auto-advance)
- **差分規模（`v2.25.3` からの純差分）**: **69 ファイル変更**（追加約 4,050 行 / 削除約 184 行、うち新規 Kiosk パッケージ 8 ファイル・音声効果音アセット 6 ファイル・単体テスト 11 ファイル）

---

## 1. ビルド・パッケージ仕様

| 項目 | 内容 |
| :--- | :--- |
| アプリ表示名 | `AnkiDroid AA` |
| パッケージ名 (`applicationId`) | `com.ichi2.anki.autoadvance`（公式版 `com.ichi2.anki` と同一端末に共存インストール可能） |
| ベースバージョン | `v2.25.3`（現行ビルド: `versionName = 2.25.3-aa.9` / `versionCode = 322503309`） |
| 対象 ABI / SDK | `arm64-v8a`（`minSdk = 24`, `targetSdk = 36`） |
| ContentProvider Authority | `com.ichi2.anki.autoadvance.flashcards` |
| DB 読み書き権限 | `com.ichi2.anki.autoadvance.permission.READ_WRITE_DATABASE` |
| リリースビルドコマンド | `./gradlew :AnkiDroid:assemblePlayRelease -PabiFilter=arm64-v8a -PcustomSuffix="autoadvance" -PcustomName="AnkiDroid AA"` |

---

## 2. リポジトリのブランチ構成

| ブランチ | 役割 |
| :--- | :--- |
| `main` | Upstream（`ankidroid/Anki-Android`）同期用のクリーンなデフォルトブランチ（独自変更なし） |
| `stable/v2.25.3-auto-advance` | `v2.25.3` ベースのカスタム安定版ソースブランチ（全カスタム機能・修正を収録） |
| `apk-download` | ビルド済み `AnkiDroid-AA-arm64-v8a.apk` および配布案内 `README.md` 収録ブランチ |
| `fix/auto-advance-legacy` | 旧学習画面（`Reviewer` / `AutomaticAnswer`）の Auto Advance バグ修正切り出しブランチ（PR #1） |
| `fix/auto-advance-new-reviewer` | 新学習画面（`ReviewerViewModel` / `AutoAdvance`）の Auto Advance バグ修正切り出しブランチ（PR #2） |
| `fix/auto-advance-timer` | 新旧両画面の Auto Advance タイマー修正統合検証ブランチ |

---

## 3. 公式版 (`v2.25.3`) からの主な変更内容（全 8 領域）

### 3.1 Auto Advance（自動進行）のタイマー・状態遷移バグ修正

新学習画面・旧学習画面の双方で、手動操作やカード状態遷移と自動進行タイマーが競合して意図せずカードがめくれたり次のカードへ進んでしまう問題を修正しました。

- **新学習画面（`AutoAdvance`, `AutoAdvanceSettings`, `ReviewerViewModel`）**
  - `onShowQuestion()` / `onShowAnswer()` の開始時に質問側・回答側の両タイマー Job を確実にキャンセル（`cancelQuestionAndAnswerActionJobs()`）。
  - 設定読み込み完了後に `settings !== currentSettings` を再検証し、カード切り替え後に古いカードの設定でタイマーがスケジュールされる競合を防止。
  - `showAnswerInternal()`, `undo()`, `redo()`, `loadAndPlayMedia()`（音声完了待ち有効時）の開始時に保留中の Auto Advance タイマーをキャンセル。
  - `deleteNote()`, `buryCard()`, `buryNote()`, `suspendCard()`, `suspendNote()` の `undoableOp` に `handler = this` を渡し、`opExecuted` 側の重複 `updateCurrentCard()` 呼び出しを抑制しつつ `actionsMutex` で直列化。
  - `waitForAudio` を `config.waitForAudio && config.autoplay` として評価し、「音声の自動再生が OFF なのに音声完了待ちでタイマーが動かなくなる」状態を解消。
- **旧学習画面（`AutomaticAnswer`, `AbstractFlashcardViewer`, `Reviewer`）**
  - `delayedShowQuestion()` / `delayedShowAnswer()` で `postDelayed` 前に既存コールバックを除去し、`onDisplayQuestion()` / `onDisplayAnswer()` で両方向のタスクを停止。
  - `undo()` / `redo()` / `bury*()` / `suspend*()` 実行前にタイマー停止と `stopCardMediaPlayer()` を実行。
  - `mediaCompletionGeneration` カウンタを導入し、前カードや別状態の遅延 `onMediaGroupCompleted()` コールバックが現在のカードのタイマーを起動しないよう保護。
  - `automaticAnswerShouldWaitForMedia()` で `cardMediaPlayer.config?.autoplay == true` を必須化。

---

### 3.2 メディア再再生と Auto Advance の連動強化・裏面メディア単体再生

音声付きカードの学習中に聞き直しや自動進行の ON/OFF を行った際の挙動を改善し、裏面音声のみを聞き直せる専用アクションを追加しました。

- **メディア再再生時の Auto Advance タイマーリセット（`ReviewerViewModel`, `AbstractFlashcardViewer`, `AutomaticAnswer`）**
  - `Replay media`（`PLAY_MEDIA`）実行時、`waitForAudio` が有効なら進行中のタイマーを一旦キャンセルして**再再生完了後にタイマーを再開**し、無効なら現在面のタイマーを最初からカウントし直します。
- **「回答のメディアを再再生（`Replay answer media`）」アクション追加（`ViewerAction.PLAY_ANSWER_MEDIA`, `ViewerCommand.PLAY_ANSWER_MEDIA`）**
  - 裏面（解答面）を表示中、質問面＋解答面の全メディアではなく**解答面のメディアのみ**を再再生できるコントロール割り当てを追加（表面表示中に実行した場合は通常のメディア再再生として動作）。
  - ジェスチャー・キー・ゲームパッド・アプリバーボタンに割り当て可能（日英ローカライズ対応）。
- **Auto Advance 無効化時のメディア即時停止（`ReviewerViewModel`, `Reviewer`, `CardMediaPlayer`）**
  - 自動進行を OFF に切り替えた瞬間、再生中のカード音声および TTS を即座に停止するよう変更。
  - `CardMediaPlayer.isPlaying` を `playAvTagsJob != null` から `playAvTagsJob?.isActive == true` に修正し、再生完了後の状態判定を適正化。

---

### 3.3 学習画面のサウンドフィードバック（効果音）と Good ミュート設定

画面を見ずに学習する際にも操作結果が直感的に分かるよう、新学習画面に低遅延の効果音フィードバックを実装しました。

- **`SoundPool` ベースの専用サウンドフィードバック（`ReviewerSoundFeedback`, `ReviewerFragment`）**
  - `AudioAttributes.USAGE_MEDIA` / `CONTENT_TYPE_MUSIC` を使用し、カード音声や TTS と同じメディア音量ストリームで再生。
  - 聴覚疲労を抑えたマリンバ／ソフトチャイム系 WAV アセット（`res/raw/sound_feedback_*.wav`）を収録し、再生ごとに微細なピッチ揺らぎ（`0.994x`〜`1.006x`）を付与：
    - `Again`: 落ち着いた下降ダブルタップ音（ミス・再学習の明確な識別）
    - `Hard`: 控えめなシングルアップタップ音
    - `Good`: 明るい完全五度上昇チャイム
    - `Easy`: 軽やかな3音オクターブ上昇シマー
    - `Auto Advance ON / OFF`: カード回答音と区別しやすい `Fadd9` 上昇／下降シンセチャイム
- **「Good の効果音を鳴らさない」設定スイッチ（`Prefs.soundFeedbackMuteGood`）**
  - `設定 > 学習画面`（`Settings > Study screen`）に追加（デフォルト: **OFF**）。
  - ON にすると最も回答頻度の高い `Good` の効果音のみをミュートし、`Again` / `Hard` / `Easy` および `Auto Advance ON/OFF` 切り替え時のみ効果音を鳴らします。

---

### 3.4 外部連携（Tasker 等）用 Auto Advance トグル Broadcast Intent

イヤホンボタン・メディアボタン・自動化アプリ（Tasker / MacroDroid 等）から、画面遷移なしで学習中の Auto Advance を切り替えられる Broadcast Receiver を実装しました。

- **仕様（`IntentHandler.ACTION_TOGGLE_AUTO_ADVANCE`, `ReviewerFragment`, `Reviewer`）**
  - Action: `com.ichi2.anki.TOGGLE_AUTO_ADVANCE`（`Intent.CATEGORY_DEFAULT` 対応）
  - 新学習画面・旧学習画面それぞれの `onStart()`〜`onStop()` のライフサイクル中のみ動的に登録されるため、**実際に学習画面を開いている間だけ反応**し、デッキ一覧など他画面やバックグラウンド時には誤作動しません。
- **呼び出し例**
  - **ADB コマンド**:
    ```bash
    adb shell am broadcast -a com.ichi2.anki.TOGGLE_AUTO_ADVANCE -p com.ichi2.anki.autoadvance
    ```
  - **Tasker（Send Intent アクション）**:
    - Action: `com.ichi2.anki.TOGGLE_AUTO_ADVANCE` / Cat: `Default` / Package: `com.ichi2.anki.autoadvance` / Target: `Broadcast Receiver`

---

### 3.5 学習中・プレビュー中の BGM 連続ダッキング（音量低下維持）

他アプリで音楽・環境音を流しながら学習する際、カードの音声タグ再生のたびに BGM の音量が毎回下がったり戻ったりする（ポンピング現象）のを防ぐ機能を追加しました。

- **連続オーディオフォーカス保持（`CardAudioFocusManager`, `SoundTagPlayer`, `AbstractFlashcardViewer`, `CardViewerFragment`）**
  - 学習画面またはプレビュー画面がフォアグラウンドにある間、`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` を継続保持し、カード音声の再生完了後も画面を離れるまで他アプリの BGM を一定の控えめな音量に保ちます。
  - 画面を離れた際（`onPause` / `onStop`）や設定 OFF 時には速やかに AudioFocus を解放します。
- **設定スイッチ（`Prefs.duckBackgroundAudio`）**
  - `設定 > 復習`（`Settings > Reviewing`）に **「学習中は背景音楽の音量を下げ続ける」**（`Duck background music while studying`）を追加（デフォルト: **ON**）。

---

### 3.6 共存インストール時の `CardContentProvider` 権限・Authority 修正

`applicationId` を変更したカスタムビルド（`com.ichi2.anki.autoadvance`）を公式版 AnkiDroid（`com.ichi2.anki`）と共存させた際の Provider 競合・権限判定不整合を修正しました。

- **`CardContentProvider` の動的 Authority / Permission 化**
  - `FlashCardsContract.AUTHORITY`（`com.ichi2.anki.flashcards` 固定）のハードコード参照を `${BuildConfig.APPLICATION_ID}.flashcards` および `${BuildConfig.APPLICATION_ID}.permission.READ_WRITE_DATABASE` に置き換え、マニフェスト宣言と実行時の URI マッチング・権限検証が常に一致するよう修正しました。

---

### 3.7 Kiosk モード（任意 QR ロック／解除 & 学習カード数に応じた自由時間）

ADB の Device Owner（`LockTask`）権限を利用して、端末で **AnkiDroid AA のみ** を起動する Kiosk モードを実装しました。音量ボタンと電源ボタン（スリープ／電源メニュー）はロック中もそのまま使用できます。

- **任意の QR コードによるロック／解除（`KioskQrScannerActivity`, `KioskQrDecoder`, `KioskManager`）**
  - CameraX + ZXing によるオフライン内蔵 QR スキャナーを搭載（背面／前面カメラ切替・ライト・暗所／反転 QR 対応）。
  - アンロック状態で任意の QR コードをスキャンして鍵として登録（SHA-256 ハッシュのみ保存）し、同じ QR コードでロックおよび解除を行います。
- **ADB Device Owner による強固な Kiosk 制御（`KioskDeviceAdminReceiver`, `KioskHomeActivity`, `KioskBootReceiver`, `AnkiActivity`, `ManageSpaceActivity`）**
  - ロック中は `setLockTaskPackages` + `setLockTaskFeatures(LOCK_TASK_FEATURE_GLOBAL_ACTIONS or LOCK_TASK_FEATURE_SYSTEM_INFO)` を適用し、ホーム／最近使ったアプリ／通知シェード／外部リンク・共有を遮断しつつ、**音量ボタンと電源ボタンは使用可能**に維持します。
  - `KioskHomeActivity` を永続ホーム（`CATEGORY_HOME`）に設定し、端末再起動後も自動で AnkiDroid に復帰して再ロックします。
  - Device Owner 初期設定コマンド（1回のみ）：
    ```bash
    adb shell dpm set-device-owner com.ichi2.anki.autoadvance/com.ichi2.anki.kiosk.KioskDeviceAdminReceiver
    ```
- **学習カード数に応じた他アプリ利用（自由時間）機能（`KioskManager`, `KioskBreakTimerService`, `KioskStatusDialogFragment`, `Sync.kt`, `Undo.kt`）**
  - Kiosk ロック開始時刻（`lock_started_epoch_ms`）以降の実復習ログ（`revlog` の `ease > 0 AND type IN (0, 1, 2, 3)`）をソースとして集計し、一定数ごとに自由時間を付与します（デフォルト：**100問ごとに10分**）。
  - **他端末（PC / iOS / Web 等）で学習して AnkiWeb Sync した分も自動反映**され、手動リスケジュール（`type = 4`）による誤カウントや、Undo／再同期による二重付与（水増し）を防止します。
  - **QR ロック解除／再ロック時の自由時間・進捗保持**: QR で一時解除しても、保有している自由時間（および自由時間中の残り時間）と次の報酬までのカード端数進捗（`carryover_reviewed_cards`）は 0 にリセットされずそのまま引き継がれます。
  - ロック中は Device Owner により `CAMERA` / `RECORD_AUDIO` / `POST_NOTIFICATIONS` を自動付与し、`DISALLOW_CONFIG_DATE_TIME` で端末時計の巻き戻しによるタイマー延長・`revlog` 改ざんを防止します。
  - 自由時間中は `KioskBreakTimerService` が残り時間を通知バーでカウントダウンし、「学習に戻る」ボタンで残り時間を温存して早期再ロック可能。時間切れになると自動で AnkiDroid を最前面に戻して再ロックします。
- **ロック時のご褒美ルール設定 & ビルド前デフォルト（`KioskStatusDialogFragment`, `KioskQrScannerActivity`, `gradle.properties`）**
  - 「QR で Kiosk ロック開始」を押した際に、**必要カード数（問）**と**付与する自由時間（分）**をその都度指定して QR スキャンでロック確定できます（ロック中は変更不可、次回ロック時は前回設定値を自動入力）。
  - 初回デフォルト値は `gradle.properties` の `kioskRewardCards=100` / `kioskRewardMinutes=10`（または `-PkioskRewardCards=... -PkioskRewardMinutes=...`）でビルド前に設定可能です。

---

### 3.8 「Android 画面をロック」ショートカット（音声・自動進行停止連動）

ハンズフリー・ポケット内学習中に素早くスリープへ移行できるよう、キーボード操作・タップ／ジェスチャー・ゲームパッド・アプリバーに割り当て可能な端末ロックショートカットを追加しました。

- **実装（`ViewerAction.LOCK_DEVICE`, `ViewerCommand.LOCK_DEVICE`, `ReviewerViewModel`, `ReviewerFragment`, `AbstractFlashcardViewer`, `KioskManager.lockDeviceScreen`, `KioskAccessibilityService`）**
  - 新学習画面・旧学習画面の両方に対応（`設定 > コントロール > その他 > Android 画面をロック`）。
  - ショートカット実行時、①再生中のカード音声・TTS を即時停止、②Auto Advance（自動進行）が有効なら停止、③Android 9+ でユーザー補助サービス（`KioskAccessibilityService`）が有効な場合は **`GLOBAL_ACTION_LOCK_SCREEN`** で画面ロック（**指紋認証・顔認証・Extend Unlock を維持**）、無効時は `DevicePolicyManager.lockNow()` へフォールバックします。
  - ユーザー補助サービスは画面内容の読み取り権限を持たず（`canRetrieveWindowContent="false"`）、画面ロックと登録済みコントローラーキーの検知のみを行います。

---

### 3.9 特定コントローラーによるロック解除＆最後のデッキ自動起動 & アプリ内自己アップデート

- **特定コントローラーの指定キーによるロック解除・最後のデッキ自動起動（`KioskAccessibilityService`, `KioskControllerUnlockManager`, `KioskControllerUnlockActivity`, `AnkiActivity`）**
  - Kiosk メニュー（未ロック時）から任意の Bluetooth コントローラー＋ボタンの組み合わせを登録可能（`vendorId` / `productId` / デバイス名で特定コントローラーのみ識別）。
  - ロック画面表示中にその登録コントローラーの登録キーを押すと、キー入力を消費したうえで（Auto Advance を誤発火させない）ロック解除（Extend Unlock / 非セキュアロック時は `requestDismissKeyguard()`、PIN/指紋ロック時は `setShowWhenLocked(true)` でロック画面上表示）し、**最後に開いていたデッキの学習画面（`Reviewer`）を自動起動**します（未学習カードが 0 枚の時はデッキ一覧を開きます）。
  - 学習画面表示中・ロック解除済み時はキーイベントをそのまま通すため、**Auto Advance ボタン等と完全に兼任**できます。
- **Device Owner アプリ内自己アップデート（`KioskSelfUpdater`, `KioskSelfUpdateReceiver`, `KioskStatusDialogFragment`）**
  - Kiosk メニュー（未ロック時）から **GitHub の最新リリース確認 → APK ダウンロード → `PackageInstaller.Session` による上書きインストール** をスマホ単体・PC/ADB 不要で実行可能（端末内のローカル APK ファイルからの更新にも対応）。

---

### 3.10 学習ナッジ（オーバーレイ形式の解除時／アプリ起動時学習 & 放置リマインダー通知）

強制力のない「やさしいナッジ」として、以下の 3 経路で Anki 学習を促します（いずれも対象デッキの残り枚数が 0 枚なら発動・通知しません）。

- **対象デッキ**: デフォルトは **「最後に勉強したデッキ」**（任意の特定デッキも指定可能）。
- **オーバーレイ形式の即時復帰（`StudyNudgeOverlayActivity`, `StudyNudgeManager`）**:
  - 元のアプリの上に半透明のフローティングカードとして `ReviewerFragment` を直接表示し、目標 **N 枚** 達成または **「スキップ」**／戻る操作で即座に閉じて **元のアプリへそのまま戻ります**。
- **3 つのトリガー（`StudyNudgeSettingsDialogFragment`, `KioskAccessibilityService`, `StudyNudgeReminderReceiver`）**:
  1. **スマホ解除時ナッジ**: ロック解除時に N 枚学習（クールダウン分数指定可・`0` 分で毎回）。
  2. **特定アプリ起動時ナッジ**: 選択したアプリを開いた際に N 枚学習 → 達成後は **M 分間**（可変）連続利用 OK（スキップ時も短時間の猶予あり）。
  3. **放置リマインダー通知**: 最後に学習してから **X 分** 放置すると通知を表示し、タップで対象デッキのオーバーレイ学習を起動。

---

## 4. 追加された設定・コントロール・エントリ一覧

| 種別 | 場所 | 名称（日本語 / 英語） | Preference Key / ID | デフォルト |
| :--- | :--- | :--- | :--- | :--- |
| 設定スイッチ | `設定 > 学習画面` | Good の効果音を鳴らさない / `Mute Good answer sound` | `soundFeedbackMuteGood` | `false` |
| 設定スイッチ | `設定 > 復習` | 学習中は背景音楽の音量を下げ続ける / `Duck background music while studying` | `duckBackgroundAudio` | `true` |
| コントロール | `設定 > コントロール > メディア` | 回答のメディアを再再生 / `Replay answer media` | `binding_PLAY_ANSWER_MEDIA` | 割り当てなし |
| コントロール | `設定 > コントロール > その他` | Android 画面をロック / `Lock Android screen` | `binding_LOCK_DEVICE` | 割り当てなし |
| メニュー | デッキ一覧 / 学習画面 右上「⋮」 | Kiosk モード / `Kiosk mode` | `R.id.action_kiosk_mode` | — |
| ビルド設定 | `gradle.properties` | Kiosk 自由時間の必要カード数 / 付与分数 | `kioskRewardCards` / `kioskRewardMinutes` | `100` / `10` |
| Broadcast | 学習画面表示中のみ | Auto Advance ON/OFF トグル | `com.ichi2.anki.TOGGLE_AUTO_ADVANCE` | — |

---

## 5. 公式版から変更・追加されたファイル一覧（レイヤー別）

| レイヤー | 変更・追加ファイル |
| :--- | :--- |
| **ビルド・依存関係** | `gradle.properties`, `gradle/libs.versions.toml`, `AnkiDroid/build.gradle` |
| **マニフェスト・Device Admin・Accessibility** | `AnkiDroid/src/main/AndroidManifest.xml`, `AnkiDroid/src/amazon/AndroidManifest.xml`, `AnkiDroid/src/main/res/xml/device_admin_kiosk.xml`, `AnkiDroid/src/main/res/xml/kiosk_accessibility_service.xml` |
| **Kiosk パッケージ（新規）** | `AnkiDroid/src/main/java/com/ichi2/anki/kiosk/` 配下 13 ファイル（`KioskManager.kt`, `KioskQrScannerActivity.kt`, `KioskQrDecoder.kt`, `KioskStatusDialogFragment.kt`, `KioskBreakTimerService.kt`, `KioskHomeActivity.kt`, `KioskDeviceAdminReceiver.kt`, `KioskBootReceiver.kt`, `KioskAccessibilityService.kt`, `KioskControllerUnlockManager.kt`, `KioskControllerUnlockActivity.kt`, `KioskSelfUpdater.kt`, `KioskSelfUpdateReceiver.kt`） |
| **新学習画面（Reviewer UI / VM）** | `ReviewerFragment.kt`, `ReviewerViewModel.kt`, `ReviewerSoundFeedback.kt`（新規）, `AutoAdvance.kt`, `AutoAdvanceSettings.kt`, `ReviewerMenuView.kt`, `ViewerAction.kt` |
| **旧学習画面・共通メディア** | `AbstractFlashcardViewer.kt`, `Reviewer.kt`, `AutomaticAnswer.kt`, `ViewerCommand.kt`, `CardAudioFocusManager.kt`（新規）, `CardMediaPlayer.kt`, `SoundTagPlayer.kt`, `CardViewerFragment.kt`, `CardViewerViewModel.kt` |
| **アプリ共通・同期・Provider** | `AnkiActivity.kt`, `DeckPicker.kt`, `Sync.kt`, `Undo.kt`, `IntentHandler.kt`, `NotificationChannel.kt`, `ManageSpaceActivity.kt`, `CardContentProvider.kt`, `Prefs.kt`, `AnalyticsConstants.kt` |
| **リソース（文字列・設定・音）** | `res/values/02-strings.xml`, `res/values-ja/02-strings.xml`, `res/values/10-preferences.xml`, `res/values-ja/10-preferences.xml`, `res/values/ids.xml`, `res/values/preferences.xml`, `res/xml/preferences_reviewer.xml`, `res/xml/preferences_reviewer_controls.xml`, `res/xml/preferences_reviewing.xml`, `res/menu/deck_picker.xml`, `res/menu/reviewer.xml`, `res/raw/sound_feedback_*.wav`（6種） |
| **単体テスト** | `KioskManagerTest.kt`, `KioskQrDecoderTest.kt`, `KioskSelfUpdaterTest.kt`, `KioskControllerUnlockManagerTest.kt`, `ReviewerViewModelTest.kt`, `ReviewerTest.kt`, `ReviewerFragmentTest.kt`, `ReviewerSoundFeedbackTest.kt`, `AutoAdvanceTest.kt`, `AutomaticAnswerTest.kt`, `CardAudioFocusManagerTest.kt`, `CardContentProviderTest.kt`, `ViewerCommandTest.kt` |

---

## 6. コミット履歴 & リリース履歴（`v2.25.3` 以降）

### 6.1 コミット一覧（`d9bf072f81..HEAD`）

| Commit | 日付 | 概要 |
| :--- | :--- | :--- |
| `fa6cb322f1` | 2026-11-14 | `fix(reviewer): cancel pending auto-advance timers on state change and undo` |
| `e8b25b65b5` | 2026-11-14 | `feat(reviewer): add sound feedback for answer and auto-advance toggle` |
| `477ca33ff7` | 2026-11-14 | `fix(reviewer): route feedback tones through media audio stream` |
| `25867500ad` | 2026-11-14 | `fix(reviewer): fix AudioTrack MODE_STATIC state check before write` |
| `f66eb43a1a` | 2026-11-14 | `feat(reviewer): add broadcast intent to toggle auto advance while studying` |
| `1dc2749707` | 2026-11-14 | `feat(reviewer): redesign sound feedback with modern polyphonic chimes` |
| `df625ca399` | 2026-11-14 | `feat(reviewer): use soft marimba SoundPool assets and add mute-Good option` |
| `29baf489e0` | 2026-11-17 | `feat(reviewer): reset auto advance on media replay and add answer-only media action` |
| `d3063deaa8` | 2026-11-18 | `feat(reviewer): stop active media playback when disabling auto advance` |
| `8b23af4c18` | 2026-11-18 | `test(reviewer): await IO-dispatched settings and media completion in ReviewerViewModelTest` |
| `c62f821d6e` | 2026-11-18 | `test(reviewer): clean up ReviewerViewModelTest replay waits` |
| `3242287303` | 2026-11-18 | `test(reviewer): make auto advance media tests deterministic` |
| `2b42253a4d` | 2026-11-18 | `feat(audio): add continuous background music ducking during study and preview` |
| `3ee7dc57c1` | 2026-11-23 | `fix(provider): use BuildConfig.APPLICATION_ID for CardContentProvider authority and permission` |
| `5935e30bc8` | 2026-11-25 | `docs: add custom changes summary for AnkiDroid AA` |
| `de1e1ad479` | 2026-11-26 | `feat(kiosk): add Device Owner kiosk mode with QR lock and review reward breaks` |
| `0674d9e602` | 2026-11-27 | `feat(kiosk): reconcile reward break count from revlog across AnkiWeb sync` |
| `aca36c3ae5` | 2026-11-27 | `fix(kiosk): preserve banked break time and card progress across QR unlock and re-lock` |
| `8b875a47d6` | 2026-12-01 | `feat(reviewer): add Lock Android screen shortcut stopping media playback` |
| `c00af4ed83` | 2026-12-01 | `feat(kiosk): allow setting reward cards and break minutes when locking via QR` |
| `621910814d` | 2026-12-01 | `chore(build): bump versionCode to 22503307 (arm64-v8a: 322503307) and versionName to 2.25.3-aa.7` |

### 6.2 GitHub Releases

| Release Tag | 対応コミット | 主な内容 |
| :--- | :--- | :--- |
| [`v2.25.3-aa.1`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.1) | `3ee7dc57c1` | Auto Advance 修正・裏面音声再再生・効果音・BGM ダッキング・Tasker 連携・共存対応 |
| [`v2.25.3-aa.2`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.2) | `de1e1ad479` | ADB Device Owner Kiosk モード（任意 QR ロック／解除 & 100問=10分の自由時間）追加 |
| [`v2.25.3-aa.3`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.3) | `0674d9e602` | Kiosk 自由時間の他端末 AnkiWeb Sync（`revlog` 照合）対応・時計変更防止・録音権限自動付与 |
| [`v2.25.3-aa.4`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.4) | `aca36c3ae5` | QR ロック解除／再ロック時の保有自由時間・カード端数進捗の引き継ぎ対応 |
| [`v2.25.3-aa.5`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.5) | `8b875a47d6` | 「Android 画面をロック」ショートカット（音声・自動進行停止連動）追加 |
| [`v2.25.3-aa.6`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.6) | `c00af4ed83` | QR ロック開始時のご褒美ルール（必要カード数・付与分数）設定ダイアログ追加 |
| [`v2.25.3-aa.7`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.7) | `621910814d` | `versionCode` 引き上げ（`322503307`）・`versionName` 明示化（`2.25.3-aa.7`） |
| [`v2.25.3-aa.8`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.8) | 最新 | 指紋対応画面ロック（Accessibility）・特定コントローラーによるロック解除＆最後のデッキ自動起動・GitHub/ローカル APK 自己アップデート追加 |
