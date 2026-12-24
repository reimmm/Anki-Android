# AnkiDroid AA カスタム変更・公式差分まとめ (`stable/v2.25.3-auto-advance`)

> [!NOTE]
> Assisted-by: Antigravity

公式 Upstream（[`ankidroid/Anki-Android`](https://github.com/ankidroid/Anki-Android)）の安定版タグ **`v2.25.3` (`d9bf072f81`)** をベースに、ハンズフリー学習・Auto Advance（自動進行）・音声学習・Kiosk 専用端末化を追加したカスタムビルド（**AnkiDroid AA**）の全差分ドキュメントです。

- **Upstream 比較リンク**: [`d9bf072f81...stable/v2.25.3-auto-advance`](https://github.com/reimmm/Anki-Android/compare/d9bf072f81...stable/v2.25.3-auto-advance)
- **差分規模（`v2.25.3` からの純差分）**: **117 ファイル変更**（追加 13,894 行 / 削除 246 行、うち新規 Kiosk/ナッジ/端末管理パッケージ 18 ファイル・ステルス/AOD/AAハブパッケージ 18 ファイル・音声効果音/耳サインアセット 14 ファイル・単体テスト 15 ファイル）

---

## 1. ビルド・パッケージ仕様

| 項目 | 内容 |
| :--- | :--- |
| アプリ表示名 | `AnkiDroid AA` |
| パッケージ名 (`applicationId`) | `com.ichi2.anki.autoadvance`（公式版 `com.ichi2.anki` と同一端末に共存インストール可能） |
| ベースバージョン | `v2.25.3`（現行ビルド: `versionName = 2.25.3-aa.16` / `versionCode = 322503316`） |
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

## 3. 公式版 (`v2.25.3`) からの主な変更内容（全 12 領域）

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

### 3.11 ステルス学習 & デジタルアシスタント連携（HUAWEI Eyewear × 8BitDo / 電池切れ対策）

HUAWEI Eyewear（オープンイヤー型イヤホン＋つるスワイプ/長押し操作）と 8BitDo コントローラー、およびコントローラー電池切れ時のポケット運用に最適化したステルス学習機能群を追加しています（学習画面「⋮」→「ステルス学習」または Kiosk 画面から設定可能）。

1. **3段階 Auto Advance + 無応答デッドマンスイッチ＆自動 Undo（`ReviewerViewModel`, `Reviewer`, `StealthStudyManager`）**:
   - Auto Advance トグル操作が **1回目: デッドマンスイッチ付き ON → 2回目: 通常 Auto Advance ON → 3回目: OFF** の 3 段階で循環します。
   - 無応答のまま自動回答・自動保留が連続 **N 枚**（1〜50枚・デフォルト 5枚）に達すると Auto Advance と音声再生を即座に停止し、直前の N 枚を自動 Undo（FSRS 崩壊防止・巻き戻し時の自動音声再生抑止）して専用停止サインを鳴らします。手動操作を行うとカウントがリセットされます。
2. **左右ステレオ・パンニング耳サイン & 片耳専用モード（`ReviewerSoundFeedback`, `SoundTagPlayer`, `AndroidTtsPlayer`, `ReadText`）**:
   - 音漏れの少ない極短モノラルクリック WAV（`sound_earsign_*.wav` 8種）を生成し、**左耳 = 問題表示／Again／Hard／Auto Advance OFF**、**右耳 = 回答表示／Good／Easy／Auto Advance ON** へパンニングします。
   - 設定で **「常に左耳のみ」「常に右耳のみ」** を選ぶと、耳サインだけでなくカード内 `[sound:...]` 音声・TTS 読み上げ（`KEY_PARAM_PAN`）も片耳出力に固定でき、従来の「柔らかいマリンバ」や「無音」への切替にも対応します。
3. **デジタルアシスタント統合（`StealthVoiceInteractionService`, `StealthVoiceInteractionSessionService`, `StealthRecognitionService`, `StealthAssistActivity`）**:
   - Android のデフォルトデジタルアシスタントアプリに登録可能で、HUAWEI Eyewear のつる長押し音声アシスタント起動や端末の電源ボタン長押しから Bluetooth HFP SCO を即座に解放し、**学習画面が表示中なら Auto Advance 切替、未起動なら最後に勉強したデッキを即起動** します。
4. **音漏れ防止安全ガード（`StealthStudyManager`, `CardMediaPlayer`, `ReadText`, `StealthSessionController`）**:
   - **Bluetooth／イヤホン未接続ブロック**: 外部オーディオ出力が未接続のときはカード音声・TTS・効果音再生および Auto Advance 開始をブロックします。
   - **切断時緊急停止 & 音量上限ガード**: `ACTION_AUDIO_BECOMING_NOISY` および `AudioDeviceCallback` でイヤホン切断を検知すると即停止し、`Settings.System.CONTENT_URI` 監視により学習中のメディア音量を指定上限（%・デフォルト 40%）以下に抑制します。
5. **HUAWEI Eyewear 取り外し停止専用 `MediaSession`（`StealthMediaSessionController`, `CardAudioFocusManager`）**:
   - 学習中のみアクティブな `MediaSessionCompat` と AudioFocus 喪失リスナーを張り、メガネ取り外しや割り込み等で一時停止すると Auto Advance とメディアを停止し、`onPlay()`／再生再開コマンドは無視して再装着での勝手な再開を防ぎます。
6. **OLED 真っ暗ブラックアウト & スマホ本体「音量＋／－」乗っ取り（`StealthOverlayView`, `StealthVolumeKeyHandler`）**:
   - 画面輝度 `0.01f`＋真っ黒オーバーレイ＋システムバー非表示で画面消灯同然の状態を保ちつつハードキー操作を受け付けます（画面 4 連続タップで解除）。
   - スマホ本体の物理「音量＋／－」ボタンのみ（`!device.isExternal` 等で Eyewear スワイプ音量や外部コントローラーを除外）を **＋短押し = Show / Good、＋長押し = AA 3段階切替、−短押し = Show / Again、−長押し = Undo / メディア再再生** に割り当てます。
7. **伏せ置きステルス黒画面（上向け即ロック）& 擬装 Boss-Key 画面（`StealthFaceDownMonitor`, `StealthOverlayView`）**:
   - 端末を机などに伏せると自動で OLED 黒画面に移行し、手首を返して上に向けると即座に学習を停止して Android 画面をロック（`GLOBAL_ACTION_LOCK_SCREEN`：時計を見た振りができる擬装動作）します。
   - **Boss-Key 擬装画面** は **AOD 風デジタル時計**（日時長押しまたは4連続タップで復帰）と **実際に計算できる電卓**（`C` または `=` 長押しで復帰）を選択できます。
8. **画面ロック／アプリ切替時の Auto Advance 自動 OFF & AOD 時計の天体回答アイコン（`aa.12`）**:
   - 画面ロック（`ACTION_SCREEN_OFF`）や他アプリへの切替（`onStop()`、画面回転や設定/アシスタントの透過表示は維持）で Auto Advance を自動的に OFF にし、再生中の音声も即停止します。
   - Boss-Key の AOD 風デジタル時計の下部に極細モノクロの **月（解答表示／Again）・環付き惑星（装飾）・太陽（解答表示／Good）** アイコンを配置し、擬装画面のままさりげなく操作できます。

---

### 3.12 ロック画面 AOD 風学習モード（8BitDo & クイック設定タイル対応）

Android のロック画面を解除せず（PIN／指紋入力なし）に、有機EL（OLED）向けの真っ黒な AOD 風専用学習画面を直接ロック画面上に呼び出して、8BitDo コントローラや端末音量キーで学習できるモードを追加しました。

- **純黒 OLED の独立 AOD 学習画面（`LockScreenAodStudyActivity`, `Theme.AnkiDroid.LockScreenAod`）**:
  - `android:showWhenLocked="true"` ＋ `android:turnScreenOn="true"` ＋ `launchMode="singleInstance"` ＋ `excludeFromRecents="true"` で起動し、`DeckPicker` や他アプリを背後に積まないため、**閉じる／電源ボタンで画面オフ（`ACTION_SCREEN_OFF`）にするだけで安全にロック画面へ戻ります**（※端末再起動直後の初回ロック解除前のみ Android の暗号化仕様で起動不可）。
  - 上部に控えめな AOD 時計・日付・電池残量・残り枚数・`AA` インジケーター・非フォーカス可能な閉じるボタン（`×`）を配置し、下部に共有化したモノクロの **月（解答表示／Again）・惑星（Boss-Key 時計擬装切替）・太陽（解答表示／Good）** アイコン（`StealthOverlayView.createCelestialRow`）を配置。
  - 60 秒ごとに `±4dp` の微小ピクセルシフト（焼き付き軽減）を行い、無操作 120 秒（Auto Advance 中を除く）で `FLAG_KEEP_SCREEN_ON` を解除して自然消灯します。
  - **低リフレッシュレート優先・省電力ヒント（`aa.16`）**: AOD 画面表示中のみ `display.supportedModes` から**同一解像度で最小リフレッシュレート**のモードを `window.attributes.preferredDisplayModeId` に設定（高リフレッシュレート張り付き防止）。API 35+ では `setFrameRateBoostOnTouchEnabled(false)` / `setFrameRatePowerSavingsBalanced(true)` / `REQUESTED_FRAME_RATE_CATEGORY_LOW` を併用します（※OS 純正 Doze 1Hz 固定とは異なり通常表示範囲の省電力化）。
- **カード表示の AOD モノクロ化（`stdHtml(..., aodMode = true)`, `ReviewerFragment.newAodLockScreenInstance()`）**:
  - `#ankidroid-aod-root.aod-lock-screen` スコープの高優先度 CSS により、テンプレート固有の背景色や画像も純黒 `#000000`＋控えめなモノクログレー（画像はグレースケール・低輝度）に統一し、ツールバー・回答ボタン・明るいスナックバーを非表示化。
  - 8BitDo コントローラの全キーバインド・スマホ本体の音量＋／－マッピング・ステレオ耳サイン・Auto Advance 設定がそのまま動作します（ヘッダー／フッター部品はすべて `isFocusable = false` のため誤フォーカス・誤クリックなし）。
- **呼び出し経路（`AnkiDroid AA` →「ロック画面 AOD・起動設定」で切替・明るさ 1〜80% 調整可能）**:
  1. **クイック設定タイル「Anki AOD」（`LockScreenAodTileService`）**: `unlockAndRun()` を呼ばずに `PendingIntent`（API 34+）/ `Intent`（API 24〜33）でロック画面上から 1 タップ起動（API 33+ では設定ダイアログ内のボタンから `StatusBarManager.requestAddTileService` で追加可）。
  2. **登録済み 8BitDo キー（`KioskAccessibilityService`, `KioskControllerUnlockActivity`）**: ロック中に登録キーを押すと、キー入力を消費したうえで（Auto Advance 誤発火防止）直接 AOD 風学習画面を起動。
  3. **デジタルアシスタント起動（`StealthAssistActivity`）**: ロック中の Eyewear つる長押し等から起動した場合も AOD 風学習画面で開きます。
- **AOD 中の音声・動画タグ非表示 & イヤホン限定音声（`aa.14` 継続・`aa.15` デザイン復元）**:
  - **表示デザインは `aa.13` へ復元（`aa.15`）**: `aa.14` で一時導入した片面専用モード（`AodCardDisplayMode`）・中央揃え/細字 CSS・`hr#answer` 非表示・`表`/`裏` ラベルを撤廃し、元の通常両面カード配置（`padding: 8px 6px`）・テンプレートフォントウェイト・ヘッダー表示に戻しました。
  - **音声／動画タグの非表示維持（`replaceAvRefsWithPlayButtons(..., forceHidePlayButtons = true)` + `AodCardFormatter.stripAudioAndMediaMarkup` + CSS）**: 再生ボタン（`.replay-button` / `.soundLink` / `playsound:`）、`<audio>`、`<video>`、`[sound:...]`、`[anki:play:...]` のみを画面上から除去しつつ、`CardMediaPlayer` 側の AV タグは維持するためイヤホン接続時の音声再生は継続動作します。
  - **AOD 中のイヤホン接続限定オーディオガード維持**: グローバルの `btAudioOnlyEnabled` が OFF でも、AOD 学習中（`forceRequireExternalAudio` / `LockScreenAodStudyActivity.isVisible()`）は常に外部オーディオ未接続時のスピーカー出力・効果音・Auto Advance 開始をブロックし、切断時は即停止します。
- **役割別 6 グループ `AnkiDroid AA` 統合メニュー＆共通 UI（`aa.15`）**:
  - オーバーフローメニュー（`⋮`）の `AnkiDroid AA`（`R.id.action_aa_menu`）から開くハブダイアログ（`AaHubDialogFragment`）を、機能追加順ではなく役割別の 2 見出し・6 グループ構成に再整理し、全 7 ダイアログを共通 UI ビルダー **`AaDialogUi`**（primary 色セクション見出し・区切り線・シェブロン付きカード・統一スイッチ/入力/ボタン）へ統一しました：
    - **学習画面限定クイック操作**: `OLED 黒画面` / `Boss-Key 擬装` / `今すぐ AOD 風学習画面を開く`
    - **学習カスタマイズ**:
      1. **画面・AOD・擬装**（`AaDisplaySettingsDialogFragment`）: AOD 有効化/明るさ/プレビュー、伏せ置き黒画面、Boss-Key 擬装スタイル
      2. **音声・イヤホン安全**（`AaAudioSettingsDialogFragment`）: 効果音・耳チャンネル、`Good` ミュート（`Prefs.soundFeedbackMuteGood` 同期）、BT/イヤホン限定、音量上限、Eyewear 取り外し停止、BGM 連続ダッキング（`Prefs.duckBackgroundAudio` 同期）
      3. **操作・自動進行・起動**（`AaControlsSettingsDialogFragment`）: Auto Advance デッドマン、スマホ本体音量キー、8BitDo 起動キー、クイックタイル追加、デジタルアシスタント設定
    - **習慣化・端末管理**:
      4. **学習ナッジ・リマインダー**（`StudyNudgeSettingsDialogFragment`）: 対象デッキ・解除時/アプリ起動時/放置通知（重複していたユーザー補助ボタンを削除）
      5. **Kiosk モード（QR ロック）**（`KioskStatusDialogFragment`）: ロック状態/QR 鍵/ご褒美自由時間のみに特化（未設定時の 1 行案内あり）
      6. **権限・アプリ更新**（`AaSystemDialogFragment`）: ユーザー補助（1 箇所へ集約）、Device Owner / ADB コマンドコピー、現在バージョン表示、GitHub / ローカル APK 自己アップデート

---

## 4. 追加された設定・コントロール・エントリ一覧

| 種別 | 場所 | 名称（日本語 / 英語） | Preference Key / ID | デフォルト |
| :--- | :--- | :--- | :--- | :--- |
| 設定スイッチ | `設定 > 学習画面` / `AnkiDroid AA` > 音声 | Good の効果音を鳴らさない / `Mute Good answer sound` | `soundFeedbackMuteGood` | `false` |
| 設定スイッチ | `設定 > 復習` / `AnkiDroid AA` > 音声 | 学習中は背景音楽の音量を下げ続ける / `Duck background music while studying` | `duckBackgroundAudio` | `true` |
| コントロール | `設定 > コントロール > メディア` | 回答のメディアを再再生 / `Replay answer media` | `binding_PLAY_ANSWER_MEDIA` | 割り当てなし |
| コントロール | `設定 > コントロール > その他` | Android 画面をロック / `Lock Android screen` | `binding_LOCK_DEVICE` | 割り当てなし |
| コントロール | `設定 > コントロール > その他` | OLED 真っ暗ブラックアウト切替 / `Toggle OLED blackout` | `binding_TOGGLE_STEALTH_BLACKOUT` | 割り当てなし |
| コントロール | `設定 > コントロール > その他` | Boss-Key 擬装画面切替 / `Toggle Boss-Key screen` | `binding_TOGGLE_BOSS_KEY` | 割り当てなし |
| メニュー | デッキ一覧 / 学習画面 右上「⋮」 | `AnkiDroid AA`（役割別 6 グループ統合ハブ） | `R.id.action_aa_menu` | — |
| クイック設定タイル | Android 通知シェード | `Anki AOD`（ロック画面学習） | `LockScreenAodTileService` | — |
| 設定項目 | `AnkiDroid AA` > 画面・AOD・擬装 | AOD 起動有効化 / 明るさ（1〜80%） | `lock_screen_aod_enabled` / `lock_screen_aod_brightness_percent` | `true` / `15` |
| OS 連携 | Android 設定 > デジタルアシスタント | デジタルアシスタント起動（`VoiceInteractionService` / `ACTION_ASSIST`） | `StealthVoiceInteractionService` / `StealthAssistActivity` | — |
| ビルド設定 | `gradle.properties` | Kiosk 自由時間の必要カード数 / 付与分数 | `kioskRewardCards` / `kioskRewardMinutes` | `100` / `10` |
| Broadcast | 学習画面表示中のみ | Auto Advance ON/OFF・3段階トグル | `com.ichi2.anki.TOGGLE_AUTO_ADVANCE` | — |

---

## 5. 公式版から変更・追加されたファイル一覧（レイヤー別）

| レイヤー | 変更・追加ファイル |
| :--- | :--- |
| **ビルド・依存関係** | `gradle.properties`, `gradle/libs.versions.toml`, `AnkiDroid/build.gradle` |
| **マニフェスト・権限・サービス定義** | `AnkiDroid/src/main/AndroidManifest.xml`, `AnkiDroid/src/amazon/AndroidManifest.xml`, `AnkiDroid/src/main/res/xml/device_admin_kiosk.xml`, `AnkiDroid/src/main/res/xml/kiosk_accessibility_service.xml`, `AnkiDroid/src/main/res/xml/stealth_voice_interaction_service.xml`, `AnkiDroid/src/main/res/xml/stealth_recognition_service.xml` |
| **Kiosk / ナッジ / 端末管理パッケージ（新規）** | `AnkiDroid/src/main/java/com/ichi2/anki/kiosk/` 配下 18 ファイル（`KioskManager.kt`, `KioskQrScannerActivity.kt`, `KioskQrDecoder.kt`, `KioskStatusDialogFragment.kt`, `KioskBreakTimerService.kt`, `KioskHomeActivity.kt`, `KioskDeviceAdminReceiver.kt`, `KioskBootReceiver.kt`, `KioskAccessibilityService.kt`, `KioskControllerUnlockManager.kt`, `KioskControllerUnlockActivity.kt`, `KioskSelfUpdater.kt`, `KioskSelfUpdateReceiver.kt`, `StudyNudgeManager.kt`, `StudyNudgeOverlayActivity.kt`, `StudyNudgeReminderReceiver.kt`, `StudyNudgeSettingsDialogFragment.kt`, `AaSystemDialogFragment.kt`） |
| **ステルス学習 / ロック画面 AOD / AA ハブパッケージ（新規）** | `AnkiDroid/src/main/java/com/ichi2/anki/stealth/` 配下 18 ファイル（`StealthStudyManager.kt`, `StealthSessionController.kt`, `StealthOverlayView.kt`, `StealthVolumeKeyHandler.kt`, `StealthFaceDownMonitor.kt`, `StealthMediaSessionController.kt`, `StealthVoiceInteractionService.kt`, `StealthVoiceInteractionSessionService.kt`, `StealthRecognitionService.kt`, `StealthAssistActivity.kt`, `LockScreenAodStudyActivity.kt`, `LockScreenAodTileService.kt`, `AodCardFormatter.kt`, `AaDialogUi.kt`, `AaHubDialogFragment.kt`, `AaDisplaySettingsDialogFragment.kt`, `AaAudioSettingsDialogFragment.kt`, `AaControlsSettingsDialogFragment.kt`） |
| **新学習画面（Reviewer UI / VM）** | `ReviewerFragment.kt`, `ReviewerViewModel.kt`, `ReviewerSoundFeedback.kt`（新規）, `AutoAdvance.kt`, `AutoAdvanceSettings.kt`, `ReviewerMenuView.kt`, `ViewerAction.kt`, `PreviewerHelpers.kt` |
| **旧学習画面・共通メディア・TTS** | `AbstractFlashcardViewer.kt`, `Reviewer.kt`, `AutomaticAnswer.kt`, `ViewerCommand.kt`, `CardAudioFocusManager.kt`（新規）, `CardMediaPlayer.kt`, `SoundTagPlayer.kt`, `SoundUtils.kt`, `AndroidTtsPlayer.kt`, `ReadText.kt`, `CardViewerFragment.kt`, `CardViewerViewModel.kt` |
| **アプリ共通・同期・Provider** | `AnkiActivity.kt`, `DeckPicker.kt`, `Sync.kt`, `Undo.kt`, `IntentHandler.kt`, `NotificationChannel.kt`, `ManageSpaceActivity.kt`, `CardContentProvider.kt`, `Prefs.kt`, `AnalyticsConstants.kt` |
| **リソース（文字列・設定・音・スタイル）** | `res/values/02-strings.xml`, `res/values-ja/02-strings.xml`, `res/values/10-preferences.xml`, `res/values-ja/10-preferences.xml`, `res/values/styles.xml`, `res/values/ids.xml`, `res/values/preferences.xml`, `res/xml/preferences_reviewer.xml`, `res/xml/preferences_reviewer_controls.xml`, `res/xml/preferences_reviewing.xml`, `res/menu/deck_picker.xml`, `res/menu/reviewer.xml`, `res/raw/sound_feedback_*.wav`（6種）, `res/raw/sound_earsign_*.wav`（8種） |
| **単体テスト** | `StealthStudyTest.kt`, `StudyNudgeManagerTest.kt`, `KioskManagerTest.kt`, `KioskQrDecoderTest.kt`, `KioskSelfUpdaterTest.kt`, `KioskControllerUnlockManagerTest.kt`, `ReviewerViewModelTest.kt`, `ReviewerTest.kt`, `ReviewerFragmentTest.kt`, `ReviewerSoundFeedbackTest.kt`, `AutoAdvanceTest.kt`, `AutomaticAnswerTest.kt`, `CardAudioFocusManagerTest.kt`, `CardContentProviderTest.kt`, `ViewerCommandTest.kt` |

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
| `7b6f0fc3c4` | 2026-12-01 | `docs: consolidate full diff summary against upstream v2.25.3 [skip ci]` |
| `c00af4ed83` | 2026-12-01 | `feat(kiosk): allow setting reward cards and break minutes when locking via QR` |
| `621910814d` | 2026-12-01 | `chore(build): bump versionCode to 22503307 (arm64-v8a: 322503307) and versionName to 2.25.3-aa.7` |
| `7fd793680f` | 2026-12-04 | `feat(kiosk): add self-updater, biometric-friendly lock, and controller unlock` |
| `7eca731b6e` | 2026-12-08 | `feat(kiosk): add gentle overlay study nudges and idle reminder notifications` |
| `a78ff7a21c` | 2026-12-18 | `feat: stealth study & digital assistant (aa.10)` |
| `b1d625f4e3` | 2026-12-18 | `fix(stealth): address aa.10 audit findings for assistant, lifecycle, and media sync (aa.11)` |
| `8b3da4613c` | 2026-12-19 | `feat(stealth): stop AA on screen lock/app switch and add AOD celestial answer icons (aa.12)` |
| `5ad62d1e05` | 2026-12-23 | `feat(stealth): add lock-screen AOD study mode for 8BitDo and Quick Settings tile (aa.13)` |
| `bb146aa413` | 2026-12-23 | `feat(aod,menu): single-side media-free AOD cards, earphones-only audio, and unified AA menu (aa.14)` |
| `db70432ed7` | 2026-12-23 | `refactor(aod,menu): restore aa.13 AOD design and regroup AA menu into 6 role-based categories (aa.15)` |
| `HEAD` | 2026-12-24 | `feat(aod): prefer lowest same-resolution refresh rate and low frame-rate hints in AOD mode (aa.16)` |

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
| [`v2.25.3-aa.8`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.8) | `7fd793680f` | 指紋対応画面ロック（Accessibility）・特定コントローラーによるロック解除＆最後のデッキ自動起動・GitHub/ローカル APK 自己アップデート追加 |
| [`v2.25.3-aa.9`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.9) | `7eca731b6e` | 学習ナッジ（スマホ解除時／アプリ起動時オーバーレイ学習 & 放置リマインダー通知）追加 |
| [`v2.25.3-aa.10`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.10) | `a78ff7a21c` | ステルス学習＆デジタルアシスタント統合（3段階デッドマン AA+自動Undo、左右ステレオ/片耳耳サイン、Eyewear アシスタント起動、BT限定/音量キャップ、取り外し停止専用 MediaSession、OLED ブラックアウト+本体音量+/-操作、伏せ置き即ロック+Boss-Key 時計/電卓画面）追加 |
| [`v2.25.3-aa.11`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.11) | `b1d625f4e3` | aa.10 監査修正：ロック画面からのアシスタント起動（`onLaunchVoiceAssistFromKeyguard`）・`onPrepareShow` での UI 無効化・`RecognitionService` の `DEFAULT` カテゴリ・透過 `StealthAssistActivity` 経由の学習中判定＆旧学習画面の pause 中 AA 切替遅延・持ち上げロック時の画面フラッシュ解消・設定の即時反映・オーバーレイ破棄・`VOLUME_CHANGED_ACTION` 音量上限監視・手動メディア再生の `MediaSession` 同期・BT 未接続時の再再生ガード・旧学習画面 `buryCard()` デッドマン競合修正 |
| [`v2.25.3-aa.12`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.12) | `8b3da4613c` | 画面ロック（`ACTION_SCREEN_OFF`）・アプリ切替（`onStop`）時の Auto Advance 自動 OFF＆音声停止、AOD 時計擬装画面への極細モノクロ天体アイコン（月=解答表示/Again・中央=環付き惑星・太陽=解答表示/Good）追加 |
| [`v2.25.3-aa.13`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.13) | `5ad62d1e05` | ロック画面 AOD 風学習モード（`LockScreenAodStudyActivity`）、クイック設定タイル「Anki AOD」（`LockScreenAodTileService`）、8BitDo ロック画面起動キー／デジタルアシスタントからの直接起動、純黒 OLED カード CSS・60秒焼き付き防止シフト・月/惑星/太陽フッターアイコン追加 |
| [`v2.25.3-aa.14`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.14) | `bb146aa413` | AOD 専用片面カード表示（`SINGLE_SIDE` / `FRONT_ONLY` / `BACK_ONLY`・中央揃え・`表`/`裏` 表示）、AOD 中の音声/動画タグ完全非表示、AOD 中イヤホン限定音声ガード強制、`AnkiDroid AA` 統合メニューハブ（4カテゴリ＋AOD専用設定＋スリム化ステルス/Kioskダイアログ）への再編 |
| [`v2.25.3-aa.15`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.15) | `db70432ed7` | AOD カードデザインを `aa.13` へ復元（片面専用モード・中央揃え・細字・`表`/`裏` 表示を撤廃し、音声タグ非表示とイヤホン限定音声のみ維持）、`AnkiDroid AA` 統合メニューを役割別 2 見出し・6 グループ構成（共通 `AaDialogUi`・ユーザー補助一元化・`Prefs` 同期）へ再編 |
| [`v2.25.3-aa.16`](https://github.com/reimmm/Anki-Android/releases/tag/v2.25.3-aa.16) | 最新 | ロック画面 AOD 表示中の低リフレッシュレート最適化（同一解像度の最小 `refreshRate` モード優先＋API 35+ `REQUESTED_FRAME_RATE_CATEGORY_LOW` / タッチブースト無効化 / 省電力フレームレート有効化） |

Assisted-by: Antigravity
