# 配信互換性 — 最新main・Pixel 8実測

**開発版main `29d4c52c` · 2026年12月1日（日本）実測 · リリースタグなし。**

- **動作確認:** 通常サンプルからMediaMTXへRTMP/SRT/WHIPで送信し、独立FFmpegで映像・非無音ステレオトーンを確認しました。独立FFmpeg送信→AndroidのRTMP/SRT/WHEP受信も測定しました。Cloudflareの実測結果と再試行は下表に分けて記載しています。
- **必要な設定:** カメラ・マイクを使わずテスト信号を選択し、受信計測を明示的に有効化します。Android 17ではサンプルのローカルネットワーク権限とMac側MediaMTXの受信許可が必要でした。SDK送信指定はSDR・720p30・約3.1 Mbps・キーフレーム2秒です。
- **確認範囲:** 実画面の滑らかさ、スピーカーの実音、知覚的な音ズレ、一方向遅延、回線断からの自動復旧は未測定です。過去のエミュレーター・専用harness結果は今回の合格数へ含めません。

**OK**は記載した映像・PCM・トーンの基準を満たしたこと、**NG**は有効な試行の基準未達、**Unverified（未確認）**は証拠不足、**Excluded（対象外）**は未実施を意味します。無効な外部計測試行はSDKのNGにもOKにも数えません。

## MediaMTX

### 今回の通常サンプル・Pixel 8（29d4c52c）

| 配信側 | 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMP | RTMP | H.264（指定）→ Baseline L3.1（観測） | AAC-LC（受信観測） | FFmpeg | OK | 2/2試行が基準を充足。停止・再開始を含む |
| FFmpeg | RTMP | RTMP | H.264（送信指定）→ SDK圧縮形式は未確認 | AAC-LC（送信側、SDK圧縮形式は未確認） | HaishinKit.kt | OK | 2/2試行が基準を充足。停止・再開始を含む |
| HaishinKit.kt | SRT | SRT | H.264（指定）→ Baseline L3.1（観測） | AAC-LC（受信観測） | FFmpeg | OK | 2/2試行が基準を充足。停止・再開始を含む |
| FFmpeg | SRT | SRT | H.264（送信指定）→ SDK圧縮形式は未確認 | AAC-LC（送信側、SDK圧縮形式は未確認） | HaishinKit.kt | OK | 2/2試行が基準を充足。停止・再開始を含む |
| HaishinKit.kt | WHIP | RTSP/TCP | H.264（指定）→ Constrained Baseline L3.1（観測） | Opus（受信観測） | FFmpeg | OK | 2/2試行が基準を充足。停止・再開始を含む |
| FFmpeg | WHIP | WHEP | H.264（送信指定）→ SDK圧縮形式は未確認 | Opus（送信側、SDK圧縮形式は未確認） | HaishinKit.kt | OK | 2/2試行が基準を充足。停止・再開始を含む |

| 経路・試行 | 結果 | 映像総枚数 | SDK PTS後退 | 完全1秒音声窓 | 一方向遅延 中央値/p95 ms |
|---|---|---:|---:|---:|---|
| RTMP → RTMP, FFmpeg, 1 | OK | 544 | 未測定 | 20 | 未測定 |
| RTMP → RTMP, FFmpeg, 2 | OK | 544 | 未測定 | 20 | 未測定 |
| RTMP → RTMP, HaishinKit.kt, 1 | OK | 566 | 0 | 18 | 未測定 |
| RTMP → RTMP, HaishinKit.kt, 2 | OK | 564 | 0 | 18 | 未測定 |
| SRT → SRT, FFmpeg, 1 | OK | 545 | 未測定 | 19 | 未測定 |
| SRT → SRT, FFmpeg, 2 | OK | 545 | 未測定 | 19 | 未測定 |
| SRT → SRT, HaishinKit.kt, 1 | OK | 594 | 0 | 20 | 未測定 |
| SRT → SRT, HaishinKit.kt, 2 | OK | 595 | 0 | 20 | 未測定 |
| WHIP → RTSP/TCP, FFmpeg, 1 | OK | 551 | 未測定 | 20 | 未測定 |
| WHIP → RTSP/TCP, FFmpeg, 2 | OK | 549 | 未測定 | 20 | 未測定 |
| WHIP → WHEP, HaishinKit.kt, 1 | OK | 624 | 0 | 20 | 未測定 |
| WHIP → WHEP, HaishinKit.kt, 2 | OK | 590 | 0 | 20 | 未測定 |

RTMP/SRTの送信観測はFFmpegの別readでH.264 Baseline L3.1・AAC-LC、1280×720・48 kHzステレオでした。WHIP送信はMediaMTXのRTSP/TCP出力を独立FFmpegで復号し、H.264 Constrained Baseline L3.1・Opusを観測しました。これはWHEPの独立受信試験ではありません。Android WHEP受信は独立FFmpegのWHIP送信で別に確認しています。

受信の完全窓数は20秒要求に対して16個以上を要求し、全ての解析済み窓で左440/右880 Hz、チャンネルごとRMS ≥0.005・トーン比率 ≥0.25（±2 Hz）を要求しました。映像は試行全体で100枚以上、非無音PCMを要求します。毎秒100枚の条件ではありません。SDK受信の圧縮Codec/profile・実デコーダー名・ハード/ソフト選択はサンプルMCPで取得できず、nullのままです。

表のRTMP/SRT送信の完全窓数は、保存済みPCMをレビュー時に追加解析したものです。RTMPは各20窓、SRTは各19窓で全窓が合格しました。SRTのPCMは各19.999979秒で、20秒に1サンプルフレーム足りないため、末尾約1秒を完全窓に切り上げていません。当初の中央1秒による合否を置き換えず、追加の音声内容の証拠として区別します。ローカルのAndroid WHIP→MediaMTX→独立WHEP受信は未実施です。独立WHEPの対照試験とRTSP/TCPの成功で、この未測定経路を補いません。

#### 準備失敗・計測の修正・停止再開始

LAN権限不足時のRTMP接続待ち2回、権限変更中に停止した追加1回を未確認として保持しました。USBのTCP転送ではRTMP送信2回が合格しましたが、SRT UDPやRTCの代わりにはしません。許可後のLAN最終ペアを上表へ採用しました。

WHIP→RTMP読み出し2回ではMediaMTXがOpusを省略し、音声を確認できませんでした。続くRTSP計測2回はFFmpegに非対応オプションを渡した無効試行です。外部ツールのみ修正したRTSP/TCPペアを採用し、SDKは変更していません。

同じ通常画面で停止・開始しました。MCPはSessionの実インスタンスIDを返さないため、同一インスタンス再利用かfresh sessionかは断定しません。今回のPixel受信では以前のエミュレーターの「The surface has been released」は観測されませんでした。原因・修正は依然未確定です。

### 以前の測定（今回の実機集計と分離）

以下の版・日付・試験入口は当時の測定条件です。




#### ローカルのAndroid受信（305545fd）

Codec欄は検証済みのFFmpegコピー送信素材を示します。SDK内部の圧縮受信形式／profileは、このサンプルから独立には取得できません。メディアの観測点はMediaLinkへ渡す前です。Swift版と同じ8列を、サービス間で共通に使用します。

| 配信側 | 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|---|
| FFmpeg | RTMP | RTMP | H.264（コピー送信素材） | AAC-LC（コピー送信素材） | HaishinKit.kt | OK | アプリ再起動後の直近2件は通過。先行する停止・再開始でSurfaceエラー1件、修正済みとはしていない |
| FFmpeg | SRT | SRT | H.264（コピー送信素材） | AAC-LC（コピー送信素材） | HaishinKit.kt | OK | 停止・再開始を含む2件で、復号した左右440／880 Hzまで通過 |

##### 音声検証の証拠と制約

対象SDK／サンプルは `305545fdbb41831cc9478a8c5f74ef4d61dbe166` です。[PR #522](https://github.com/HaishinKit/HaishinKit.kt/pull/522)にdebug限定の左右トーン計測を追加しました。通常の最適化済みARM64 debug APK、Android 16/API 36エミュレーター、OpenGL ES host GPU、MediaMTX v1.21.4とFFmpeg 9.1を使用しました。カメラ・マイクは使っていません。

再利用した共通素材のSHA-256は `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`。今回改めて復号し、完全1秒のstereo内容60窓がすべて通過しました。隣接AAC PTS差50ms以上は0件、最大21.334msです。後半の旧試行で使ったAndroidの診断用録画とは別の素材対照です。

各試行は開始要求が戻ってから20秒間を観測します。試行全体で復号映像100 buffer以上、非無音PCM、各chのRMS 0.005以上・期待トーン成分0.25以上（±2 Hz）を全解析窓で満たし、完全1秒窓16件以上を合格条件にしました。端数と未対応PCMは別に記録し、完全な窓がない場合は実測トーンの不合格とせず判定不能です。

| 試行 | 復号映像buffer | 完全1秒トーン窓 | トーン内容 | 結果 | 注記 |
|---|---:|---:|---|---|---|
| RTMP 初回1 | 555 | 18 | 通過 | OK | |
| RTMP 初回2 | 0 | 0 | 判定不能 | NG | 解放済みSurfaceによるdecoder設定失敗。復号出力前に切断 |
| SRT 1 | 582 | 19 | 通過 | OK | |
| SRT 2 | 582 | 19 | 通過 | OK | 停止・再開始 |
| RTMP アプリ再起動後1 | 591 | 19 | 通過 | OK | 新しいアプリプロセス |
| RTMP アプリ再起動後2 | 574 | 18 | 通過 | OK | 同プロセスで停止・再開始 |

追加前APK `2c8819aa`でも、5秒2件と20秒2件のRTMP対照試験を行いました。すべて復号映像・非無音PCMを取得し、Surface問題は再現していません。この版は左右トーンを判定できません。対照だけでは既存問題か計測追加によるものかを確定できず、原因は断定しません。

図は接続直前の新しい計測起点から初回復号までの時間と、decoder callbackの最大間隔です。出力がない箇所は欠測として表示し、ゼロの測定値にはしません。プレイヤー起動・画面フリーズ・実A/V同期・片道遅延ではありません。

![失敗試行を含むAndroid初回復号とcallback間隔](reports/sample-local-tone-startup-and-gaps.png)

[秘密情報を除いた6試行・追加前の対照・素材検査](reports/streaming-local-tone-2026-12-01-measurements.json)。Surface問題とAndroid録画の時刻欠落は残件です。以下の以前のサンプル試行・実機観測は別の集計として保持します。

#### 通常Androidサンプルと独立した対向（2c8819aa）

**開発中サンプルMCPの試行・実測日2026年12月1日（日本時間）・未マージ候補・リリースタグなし。**

- **動作確認：** 通常のAndroidサンプルをMCPで送受信し、試行ごとの数値レポートを作れました。Android → FFmpegは停止・再開始を含む4件で動画・左右トーンの条件を満たしました。FFmpeg → Androidの4件も映像と非無音PCMを取得しましたが、音声を含む完全な判定は未確認です。
- **必要な設定：** 配信はサンプルのテスト信号を選択します。カメラ・マイク入力なしで1280×720、要求30fpsです。受信の計測は試験中だけ有効にします。独立した配信読出しではH.264 Constrained Baseline L3.2とAAC-LC、48kHz stereoを確認しました。形式上の30fps表記と実際の出力間隔は別です。
- **確認範囲：** API 36エミュレーターでの開発中サンプルの試行で、main・リリース・Pixelの検証ではありません。Android受信の左右トーン、実表示・実音、A/V同期、片道遅延は未測定です。録画MP4には音声PTSの間隔欠落が残るため診断用です。この試行ではWHIP/WHEP、Cloudflare、Bフレーム条件を再試験していません。以前の実機結果は後半の別集計として保持します。

**OK**はその行で示す復号動画と中央1秒の左右トーンの条件を満たします。**未確認**は復号出力があっても完全な判定の証拠が不足する状態、**NG**は実施した条件の不合格、**対象外**は未実施です。連続再生や体感A/V同期まで保証する件数ではありません。

すべて通常サンプル画面のViewModel／StreamSessionの操作をdebug MCPから呼び出しています。この試行ではinstrumentation APKやSwift受信を使っていません。各行は停止・再開始を挟む20秒の観測2回です。MCPからSessionの実インスタンスIDは取得できません。Android受信行は映像の復号と非無音PCMを確認済みです。「未確認」は左右トーンの検査不足と、音声PTS欠落のある診断用素材による完全な音声判定の保留を示します。

| 配信側 | 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMP | RTMP | H.264（独立した読出しで識別） | AAC-LC（独立した読出しで識別） | FFmpeg | OK | 復号555／531枚。画像の変化と左440／右880 HzのPCMを確認 |
| HaishinKit.kt | SRT | SRT | H.264（独立した読出しで識別） | AAC-LC（独立した読出しで識別） | FFmpeg | OK | 復号529／529枚。画像の変化と左440／右880 HzのPCMを確認 |
| FFmpeg | RTMP | RTMP | H.264（素材コピー、SDK受信形式は未確認） | AAC-LC（素材コピー、SDK受信形式は未確認） | HaishinKit.kt | 未確認 | 映像・非無音PCM確認済み（映像537／559 buffer）。左右トーン未測定、素材にPTS欠落 |
| FFmpeg | SRT | SRT | H.264（素材コピー、SDK受信形式は未確認） | AAC-LC（素材コピー、SDK受信形式は未確認） | HaishinKit.kt | 未確認 | 映像・非無音PCM確認済み（映像539／541 buffer）。左右トーン未測定、素材にPTS欠落 |

送信側の観測は復号画像の変化で、番号順の検査ではありません。中央トーンと、追加した完全1秒窓のPCM内容検査は通過しました。素材・通信の時刻連続性やスピーカー出力を保証する検査ではありません。

##### サンプル試行の測定詳細

- 対象SDK／サンプルは `2c8819aa3a05c466668e6eb24747a9ba0f3540b8`、基底mainは `865af431` です。開発中の依存先は[サンプルMCPのPR #522](https://github.com/HaishinKit/HaishinKit.kt/pull/522)。通常の最適化済みARM64 debug APK（`isDebuggable=false`）、OpenGL ES host GPU、Android Emulator `sdk_gphone64_arm64`、Android 16/API 36です。Mac上のMediaMTX v1.21.4、FFmpeg／FFprobe 9.1を使用しました。エミュレーターからホストへの経路を使い、ホスト型サービスの認証情報は使っていません。
- Android配信はサンプルのライブのバーとトーンです。FFmpegで20秒を復号して画像ハッシュとstereo s16le PCMを取得しました。試行用の閾値は20秒の試行全体で復号100枚以上、そのうち異なる画像10枚以上、中央1秒の各chでRMS 0.005以上・期待トーン成分0.25以上です。30fpsの性能保証をする閾値ではありません。Codec／profileは同じMediaMTXパスの別読出しで識別しました。
- Android受信はサンプル録画MP4を診断用のFFmpegコピー送信に使用しました。接続直前に計測を有効にし、開始要求が戻ってから20秒間、約1秒ごとに回収しました。初回buffer時刻の起点は接続直前に作る新しい計測インスタンスです。プレイヤー起動時刻・ネットワーク遅延ではありません。callbackの順序と間隔はMediaLinkの前で、実表示順や画面フリーズではありません。
- 録画MP4のSHA-256は `5b82ca58617d4099287da958414e45393e7b791754ba3a2314127b7d18b95137`、長さ53.531秒、H.264 Constrained Baseline L3.2／1280×720とAAC-LC／48kHz stereoです。復号PCMは51.669秒でした。中央トーンと完全1秒の51窓はすべて通過しましたが、隣接AAC PTS差50ms以上が10か所あり、最大620msです。**共通素材としては未合格**で、原因は未特定です。PCM内容の継続検査と時刻の連続性は別です。
- Androidの`toneVerified`と`physicalOutputVerified`はnullです。RMSだけで左右周波数・スピーカー・同期を合格にしません。受信映像の実Codec／profile、ハードウェア／ソフトウェアdecoder、実表示の番号順も取得していません。ライブの送出時刻がないため片道遅延はnullです。時計差補正だけで欠けた起点を復元することはできません。

図の終点はMediaLinkへ渡す前のAndroid decoder callbackです。左は計測起点から初回復号まで、右はcallbackの最大間隔です。画面遅延・フリーズ・A/V同期の比較ではありません。

![通常Androidサンプルの初回復号とcallback間隔](reports/sample-mcp-startup-and-gaps.png)

[秘密情報を除いた8試行の数値と素材の由来](reports/streaming-sample-mcp-2026-12-01-measurements.json)。録画・PCM・トークン・サーバーログは非公開です。受信行を完全なメディア検証へ進めるには、Android側のトーン／内容の観測と、時刻が連続する共通素材が必要です。

#### 以前のmain／実機測定（865af431）

Android配信→HaishinKit.swift受信です。独立したCodec観測は同じパスのRTMP読出しを使い、SRT配信パスもMediaMTXでremuxして観測しています。Swift内部の受信圧縮トラック観測とは別です。WHIPの受信Codec／payload対応は未確認で、復号寸法やPCMだけから断定しません。

| 配信側 | 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMP | RTMP | H.264 Baseline, max B=0 → h264 Baseline L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | 新規接続で停止・再配信; Swift buffer 0 ms |
| HaishinKit.kt | SRT | SRT | H.264 Baseline, max B=0 → h264 Baseline L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | 新規接続で停止・再配信; Swift buffer 0 ms |
| HaishinKit.kt | WHIP | WHEP | H.264 Baseline, max B=0 → Unverified | Opus → opus 48000 2ch (SDK input) | HaishinKit.swift | OK | 新規接続で停止・再配信; 以前の追加PCM検査NG、再配信は通過 |
| HaishinKit.kt | RTMP | RTMP | H.264 Main, max B=0 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms; receive request 2/2 |
| HaishinKit.kt | RTMP | RTMP | H.264 Main, max B=2 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms; receive request 2/2 |
| HaishinKit.kt | SRT | SRT | HEVC, max B=0 → Unverified | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | SRT | SRT | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | RTMP | RTMP | H.264 Main, max B=2 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 300 ms |
| HaishinKit.kt | SRT | SRT | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 300 ms; 追加PCM継続トーン検査NG |
| HaishinKit.kt | RTMP | RTMP | HEVC, max B=0 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | RTMP | RTMP | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | RTMP | RTMP | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 300 ms |
| HaishinKit.kt | SRT | SRT | H.264 Main, max B=0 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | SRT | SRT | H.264 Main, max B=2 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |

##### ローカル基本方式・再配信・Bフレーム

再配信は同じ専用サーバー／パスへ接続・Sessionを作り直します。同一インスタンス再利用や回線断自動復旧ではありません。0msの順序比較とSwift受信300msバッファを分け、過去フレームの破棄は追加していません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95／最大 ms | マーカー数 | 観測秒 | 時計誤差 ±ms | 実B枚数 |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| local-baseline-rtmp-2 | OK | 1050 | 0 / 0 | 293.8 / 297.8 / 349.3 | 1049 | 35.0 | 60.2 | 0 |
| local-baseline-srt-1 | OK | 1001 | 0 / 0 | 477.6 / 482.3 / 487.9 | 1001 | 33.3 | 44.7 | 0 |
| local-baseline-srt-2 | OK | 1001 | 0 / 0 | 462.8 / 466.1 / 470.7 | 1001 | 33.3 | 47.8 | 0 |
| local-baseline-whip-1 | OK | 996 | 0 / 0 | 211.5 / 216.8 / 282.3 | 996 | 33.2 | 45.3 | 0 |
| local-baseline-whip-2 | OK | 1024 | 0 / 0 | 176.6 / 193.7 / 205.2 | 1024 | 34.1 | 44.9 | 0 |
| local-main-no-b-rtmp | OK | 1024 | 0 / 0 | 175.5 / 179.9 / 224.0 | 1024 | 34.1 | 53.0 | 0 |
| local-main-b-rtmp | OK | 1012 | 0 / 0 | 324.1 / 328.3 / 372.6 | 1012 | 33.7 | 52.7 | 1082 |
| local-hevc-no-b-srt | OK | 999 | 0 / 0 | 467.9 / 484.5 / 494.6 | 999 | 33.3 | 43.7 | — |
| local-hevc-b-srt | OK | 989 | 0 / 0 | 586.5 / 601.7 / 611.4 | 989 | 32.9 | 51.8 | 59 (read-side) |
| local-baseline-rtmp-3 | OK | 996 | 0 / 0 | 168.0 / 173.1 / 185.8 | 996 | 33.2 | 59.0 | 0 |
| local-main-b-rtmp-buffer300 | OK | 988 | 0 / 0 | 628.2 / 634.1 / 645.1 | 988 | 32.9 | 57.1 | 1084 |
| local-hevc-b-srt-buffer300 | OK | 996 | 0 / 0 | 901.2 / 906.2 / 954.6 | 996 | 33.2 | 51.6 | 58 (read-side) |
| local-hevc-no-b-rtmp | OK | 997 | 0 / 0 | 185.2 / 191.0 / 220.3 | 997 | 33.2 | 46.3 | 0 (read-side) |
| local-hevc-b-rtmp | OK | 996 | 0 / 0 | 285.0 / 290.1 / 294.3 | 996 | 33.2 | 51.2 | 57 (read-side) |
| local-hevc-b-rtmp-buffer300 | OK | 987 | 0 / 0 | 591.9 / 608.8 / 627.1 | 987 | 32.9 | 59.8 | 58 (read-side) |
| local-main-no-b-srt | OK | 994 | 0 / 0 | 487.9 / 492.3 / 499.1 | 994 | 33.1 | 48.9 | 0 |
| local-main-b-srt | OK | 993 | 0 / 0 | 614.6 / 629.6 / 640.0 | 993 | 33.1 | 52.3 | 1084 |

![ローカルBフレームのCodec・受信バッファ別遅延。実表示遅延ではありません。](reports/streaming-main-2026-12-01-codec-latency.png)

![SDK復号出力でのBフレーム番号順。実画面の滑らかさではありません。](reports/streaming-main-2026-12-01-frame-order.png)

#### レビュー修正後の送信確認（f7a63e3e）

MediaMTX：

遅延はマーカーからSwift出力までの値です。実画面の遅延ではありません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / H.264 / B≤1 | OK | 993 | 0 / 0 | 563.1 / 585.1 |
| RTMP → RTMP / HEVC / B≤2 | OK | 994 | 0 / 0 | 615.0 / 620.5 |
| SRT → SRT / H.264 / B≤1 | OK | 988 | 0 / 0 | 860.6 / 864.5 |
| SRT → SRT / HEVC / B≤2 | OK | 981 | 0 / 0 | 888.8 / 896.6 |

#### 過去のローカル測定

元のmain `73260a5a`、Baseline／Bなし。新しい接続で測定しています。

遅延はマーカーからSwift出力までの値です。実画面の遅延ではありません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / Baseline / 試行1 | OK | 603 | 0 / 0 | 178.3 / 183.2 |
| RTMP → RTMP / Baseline / 試行2 | OK | 578 | 0 / 0 | 193.7 / 199.6 |
| SRT → SRT / Baseline / 試行1 | OK | 565 | 0 / 0 | 493.5 / 497.0 |
| SRT → SRT / Baseline / 試行2 | OK | 568 | 0 / 0 | 480.6 / 498.1 |
| WHIP → WHEP / Baseline / 試行1 | OK | 603 | 0 / 0 | 231.1 / 235.7 |
| WHIP → WHEP / Baseline / 試行2 | OK | 574 | 0 / 0 | 240.5 / 244.7 |

##### 追加コーデック

以前の修正後（`3b783c1a`／`864b6eba`）のHEVC Main+B／AACと、AVC送信元観測の追加試行です。

遅延はマーカーからSwift出力までの値です。実画面の遅延ではありません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / H.264 / B≤2 / 送信元観測 | OK | 994 | 0 / 0 | 607.3 / 611.1 |
| RTMP → RTMP / HEVC / B≤2 / 試行1 | OK | 988 | 0 / 0 | 606.0 / 610.6 |
| RTMP → RTMP / HEVC / B≤2 / 送信元観測 | OK | 992 | 0 / 0 | 590.0 / 606.7 |
| SRT → SRT / HEVC / B≤2 / 試行1 | OK | 988 | 0 / 0 | 896.0 / 913.4 |

HEVCは読出しTSとRTMP送信元からMain・level3.1・720pと実際のBフレームを独立に確認しました。初回HEVC RTMPのFFprobe購読は音声のみ観測し、後の送信元採取で映像メタデータを補っています。Swiftは両試行で動画・PCMを復号。HEVC/SRT再配信の確認結果ではありません。

##### Bフレームと300msバッファ

下表は以前の修正後（`3b783c1a`／`864b6eba`）のAndroid送信と300msのSwift受信バッファです。この送信リビジョンではバッファ0の比較試験をしていないため、バッファ単独の効果を示す表ではありません。

遅延はマーカーからSwift出力までの値です。実画面の遅延ではありません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / H.264 Main / B=0 | OK | 987 | 0 / 0 | 478.1 / 494.4 |
| RTMP → RTMP / H.264 Main / B≤2 / 入力15 fps | OK | 493 | 0 / 0 | 735.4 / 741.2 |
| RTMP → RTMP / H.264 Main / B≤2 / 入力60 fps | OK | 2048 | 0 / 0 | 536.4 / 546.2 |
| RTMP → RTMP / H.264 Main / B≤2 / 試行1 | OK | 993 | 0 / 0 | 658.5 / 664.2 |
| RTMP → RTMP / H.264 Main / B≤2 / 試行2 | OK | 997 | 0 / 0 | 620.8 / 634.9 |
| SRT → SRT / H.264 Main / B=0 | OK | 994 | 0 / 0 | 788.1 / 792.4 |
| SRT → SRT / H.264 Main / B≤2 / 試行1 | OK | 994 | 0 / 0 | 911.4 / 916.8 |
| SRT → SRT / H.264 Main / B≤2 / 試行2 | OK | 989 | 0 / 0 | 932.0 / 935.6 |

実入力15/60fps・エンコーダー設定30fpsの時計負荷試験も通過。60fpsではMain4.0指定でも端末出力はAVC level3.1で、レベル適合性の試験ではありません。MediaCodecはPTSのみを返し、構成したDTSはエンコーダー内部から取得した値ではありません。初期蓄積・先読みで遅延が増え、停止時の未送出先読みは破棄します。

以下の図は過去の測定（`73260a5a`、`3b783c1a`／`864b6eba`）で、最新8件の再測定ではありません。ローカル遅延はSwift出力まで、HLS遅延はFFmpeg復号までです。実画面の遅延は未測定です。

![Bフレームの先頭100出力。注記は各試行の全区間です。](reports/streaming-main-frame-order.png)


## Cloudflare Stream

### 今回の通常サンプル・Pixel 8（29d4c52c）

| 配信側 | 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMPS | HLS | H.264 Baseline（指定）→ H.264 High L3.1（HLS観測） | AAC-LC（受信観測） | FFmpeg | Unverified | 1/2試行が基準を充足。停止・再開始を含む。初回合格要求: なし/2。ライブ番号を照合 |
| HaishinKit.kt | SRT | HLS | H.264 Baseline（指定）→ H.264 High L3.1（HLS観測） | AAC-LC（受信観測） | FFmpeg | OK | 2/2試行が基準を充足。停止・再開始を含む。初回合格要求: 2/2。ライブ番号を照合 |
| HaishinKit.kt | WHIP | WHEP | H.264（指定）→ H.264（実RTP） | Opus（受信観測） | aiortc | OK | 2/2試行が基準を充足。停止・再開始を含む |
| FFmpeg | WHIP | WHEP | H.264（送信指定）→ SDK圧縮形式は未確認 | Opus（送信側、SDK圧縮形式は未確認） | HaishinKit.kt | OK | 2/2試行が基準を充足。停止・再開始を含む |

| 経路・試行 | 結果 | 映像総枚数 | SDK PTS後退 | 完全1秒音声窓 | 一方向遅延 中央値/p95 ms |
|---|---|---:|---:|---:|---|
| RTMPS → HLS, FFmpeg, 1 | Unverified | 未測定 | 未測定 | PCMなし・判定不能 | 未測定 |
| RTMPS → HLS, FFmpeg, 2 | OK | 301 | 未測定 | 10 | 未測定 |
| SRT → HLS, FFmpeg, 1 | OK | 300 | 未測定 | 10 | 未測定 |
| SRT → HLS, FFmpeg, 2 | OK | 299 | 未測定 | 10 | 未測定 |
| WHIP → WHEP, aiortc, 1 | OK | 565 | 未測定 | 20 | 未測定 |
| WHIP → WHEP, aiortc, 2 | OK | 555 | 未測定 | 19 | 未測定 |
| WHIP → WHEP, HaishinKit.kt, 1 | OK | 605 | 0 | 20 | 未測定 |
| WHIP → WHEP, HaishinKit.kt, 2 | OK | 620 | 0 | 20 | 未測定 |

RTMPS/SRTはHLSの独立FFmpeg復号です。配信開始前の通常サンプルのライブ番号をMCPの画像からOCRで取得し、HLS受信画像にその番号以上が2枚以上あることも要求しました。録画の時計は使っていません。最終の合格HLS要求は20秒を要求したものの、実際のPCMは約10秒・完全窓10個で、20秒連続視聴の合格ではありません。HLSの判定は総映像100枚以上・画像変化・中央1秒の左右トーン・ライブ番号の鮮度です。完全10窓の追加音声検査も合格しましたが、SDK受信の16窓基準とは別条件です。最初の最終RTMPS配信はHLS要求3回が未取得となった後、補助FFprobeの12秒timeoutで終了しました。試行全体は約23秒で、90秒のケース上限には到達していません。判定は未確認のままです。次の配信とSRT各配信では最初のHLS要求が古い番号を返し、要求2で鮮度確認に合格しました。HLSで観測したHigh/Main等のprofileはCloudflare出力であり、サービス入力の実profileは未確認です。

WHIP送信の対向は独立aiortc 1.9.0 / PyAV 12.3.0のWHEP受信です。FFmpeg→MediaMTXで対照確認した外部ツールで、APKへ組み込んでいません。復号映像の変化、PCM、全完全1秒窓のトーンを検査し、実際に受けたRTPのpayload type 101→H.264、96→Opus（48 kHz・2ch）を観測しました。SDPのprofile-level-idは交渉値で、入力SPSの独立解析ではありません。Android WHEP受信はFFmpeg WHIP送信との別試行です。

#### 再試行と未確認

最終採用試行の各受信要求と鮮度照合値はJSONへ保持しています。先行RTMPSでは1回目の配信のHLS要求1・2が未取得、3で復号成功、2回目は要求1で復号成功でした。先行SRTは1回目のHLS要求3回が取得不能となった後、補助FFprobeの12秒timeoutで約22秒で終了し、2回目で復号成功しました。1回目は90秒のケース上限到達ではありません。これらはライブ鮮度を照合していない診断記録として分け、最終採用ペアの成功数には含めません。最初の鮮度計測2回はRuby互換性エラーによる無効試行で、修正後の新規試行へ置き換えました。

RTMPS/SRT入力の逆方向SDK受信は未確認です。設定された視聴経路はHLS/DASHで、通常サンプルのStreamSessionはHTTP(S)をWHEPとして扱い、HLSプレーヤーを提供しません。接続先・録画・LL-HLS設定は変更していません。現在の設定や警告の不在から過去の配信設定を推定しません。

### 以前の測定（今回の実機集計と分離）





#### 以前のエミュレーター受信版（305545fd）

新しいホスト型サービスの結果には数えません。以前の結果は、元の測定版・受信実装を後半へ保持します。

#### サンプルMCP試行（2c8819aa・再実施なし）

今回の新しい成功結果には数えません。以前の実機によるCloudflare測定と再試行履歴は、元のSDK版・受信実装を明記して後半へ保持します。

#### 以前のmain／実機測定（865af431）

RTMPS/SRT→FFmpeg HLSと、WHIP→HaishinKit.swift WHEPを分けます。矢印はAndroid設定→同じ試行で独立に識別したHLS出力です。HLSのprofileをCloudflare入力側に流用しません。AndroidのSPS／slice証拠は数値資料に別記します。受信形式はFFprobeまたはFFmpeg demuxer入力記述から識別し、RGB／PCMから推定しません。

| 配信側 | 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMPS | HLS | H.264 Baseline, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | 新規接続で停止・再配信 |
| HaishinKit.kt | SRT | HLS | H.264 Baseline, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | 新規接続で停止・再配信; receive request 2/2 |
| HaishinKit.kt | WHIP | WHEP | H.264 Baseline, max B=0 → Unverified | Opus → opus 48000 2ch (SDK input) | HaishinKit.swift | OK | 新規接続で停止・再配信 |
| HaishinKit.kt | RTMPS | HLS | H.264 Main, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK |  |
| HaishinKit.kt | RTMPS | HLS | H.264 Main, max B=2 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | receive request 2/2 |
| HaishinKit.kt | SRT | HLS | H.264 Main, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | receive request 2/2 |
| HaishinKit.kt | SRT | HLS | H.264 Main, max B=2 → h264 High | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | 前の配信ケースはNG。新規配信で通過 |

提供された接続情報だけではLL-HLSの実設定と試行時イベントを取得できませんでした。設定変更は行っていません。警告がないことから設定を推定しません。[Cloudflare公式説明ではLL-HLS有効時のBフレームは非対応](https://developers.cloudflare.com/changelog/post/2026-11-19-ll-hls-b-frame-warning/)ですが、個別の起動結果の原因をこの説明だけで断定しません。

##### 試行別の測定

遅延はHLS復号出力またはSwift WHEP callbackまでで、実表示性能の比較ではありません。HLSのPTS順序は欠測で、ゼロとはしません。観測秒はSDK復号映像の区間、またはHLSの最初から最後の有効マーカーcallbackの区間で、HLSのメディア長とは別です。

Main+B/SRTの初回配信は観測量不足のNGです。受信1回目は復号840枚のうち今回の有効マーカー660枚、過去配信の180枚を除外しました。2回目は今回分480枚、3回目は期限内の完了レポートがありません。新規配信では初回受信で899枚が通過し、配信や復号そのものの失敗とは区別しています。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95／最大 ms | マーカー数 | 観測秒 | 時計誤差 ±ms | 実B枚数 |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| cloud-baseline-rtmps-1 | OK | 900 | 0 / — | 11408.8 / 15375.6 / 16076.8 | 900 | 25.6 | 52.2 | 0 |
| cloud-baseline-srt-1 | OK | 899 | 0 / — | 9550.8 / 14301.1 / 15351.6 | 899 | 23.9 | 50.5 | 0 |
| cloud-baseline-whip-1 | OK | 1024 | 0 / 0 | 230.4 / 247.5 / 256.0 | 1024 | 34.1 | 50.9 | 0 |
| cloud-main-no-b-rtmps | OK | 899 | 0 / — | 9276.5 / 13948.3 / 14959.3 | 899 | 25.9 | 54.7 | 0 |
| cloud-main-b-rtmps | OK | 897 | 0 / — | 9584.9 / 27650.4 / 29093.3 | 897 | 40.2 | 55.5 | 1083 |
| cloud-baseline-rtmps-2 | OK | 900 | 0 / — | 9221.6 / 15231.6 / 16244.2 | 900 | 25.2 | 59.1 | 0 |
| cloud-baseline-srt-2 | OK | 840 | 0 / — | 9478.0 / 29125.3 / 30497.3 | 840 | 40.2 | 51.0 | 0 |
| cloud-baseline-whip-2 | OK | 1023 | 0 / 0 | 206.7 / 222.7 / 233.4 | 1023 | 34.1 | 42.1 | 0 |
| cloud-main-no-b-srt | OK | 898 | 0 / — | 8976.9 / 14670.9 / 15622.8 | 898 | 25.3 | 77.5 | 0 |
| cloud-main-b-srt | NG | — | — / — | — / — / — | — | — | 46.9 | 1084 |
| cloud-main-b-srt-fresh-retry | OK | 899 | 0 / — | 11752.8 / 15135.5 / 15837.7 | 899 | 23.8 | 46.2 | 1084 |

#### レビュー修正後の送信確認（f7a63e3e）

Cloudflare Stream（配信H.264/AAC、HLS出力H.264 High/AAC-LC）：

遅延はマーカーからFFmpegによるHLS復号までの値で、実画面の遅延ではありません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| RTMPS → HLS / H.264 / B≤1 / 受信要求1 | OK | 898 | 0 / — | 9171.8 / 14227.0 |
| RTMPS → HLS / H.264 / B≤2 / 受信要求1 | OK | 899 | 0 / — | 9169.7 / 13959.8 |
| SRT → HLS / H.264 / B≤1 / 受信要求2 | OK | 899 | 0 / — | 9137.2 / 27244.4 |
| SRT → HLS / H.264 / B≤2 / 受信要求2 | OK | 840 | 0 / — | 9169.6 / 27390.6 |

#### 過去のCloudflare測定

元のmainのBaselineと修正後のMainを条件別に表示。各リビジョンは数値資料に残しています。

HLS遅延はマーカーからFFmpeg復号まで、WHEPはSDK出力までの値です。実画面の遅延比較には使えません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| RTMPS → HLS / Baseline / 試行1 | OK | 329 | 0 / — | 23437.0 / 25892.6 |
| RTMPS → HLS / Baseline / 試行2 | OK | 390 | 0 / — | 20474.8 / 24712.0 |
| SRT → HLS / Baseline / 試行1 | OK | 448 | 0 / — | 9569.4 / 13894.9 |
| SRT → HLS / Baseline / 試行2 | OK | 448 | 0 / — | 10006.0 / 13549.6 |
| WHIP → WHEP / Baseline / 試行1 | OK | 590 | 0 / 0 | 215.3 / 232.0 |
| WHIP → WHEP / Baseline / 試行2 | OK | 564 | 0 / 0 | 249.6 / 253.2 |
| RTMPS → HLS / Main / B≤0 / 試行1 | NG | 899 | 0 / — | 9174.3 / 13554.8 |
| RTMPS → HLS / Main / B≤0 / 試行2 | OK | 899 | 0 / — | 9297.5 / 13656.7 |
| RTMPS → HLS / Main / B≤2 / 試行1 | OK | 899 | 0 / — | 8929.6 / 13624.7 |
| RTMPS → HLS / Main / B≤2 / 試行2 | OK | 900 | 0 / — | 9045.8 / 13738.9 |
| SRT → HLS / Main / B≤0 / 試行1 | OK | 899 | 0 / — | 8327.7 / 11334.0 |
| SRT → HLS / Main / B≤2 / 試行1 | OK | 899 | 0 / — | 9023.2 / 13439.2 |
| SRT → HLS / Main / B≤2 / 試行2 | OK | 899 | 0 / — | 9106.2 / 12557.2 |

BなしRTMPSの条件判定は、再試行の成功に基づき**OK**です。修正前の履歴として、初回は899枚と左右PCMを受信した後、デバッグ統計`FrameTracker`の集計／リセット競合でクラッシュしました。この試行のNGは数値資料に保持しています。競合は[PR #520](https://github.com/HaishinKit/HaishinKit.kt/pull/520)で修正済みで、回帰テストとCIも通過しました。この修正は測定コードには含まれず、修正自体の実機確認とは区別しています。この過去の測定ではMain+Bは初回受信要求で通過しました。最新8件のCloudflare SRTは両件とも同じ配信中の2回目の受信要求で通過し、前述のBなしの新しい配信による再試行とは別です。HLSのPTS順序は未測定で0回とはせず、SDKのRTMP再生順序の証拠にはしません。


## 共通の測定条件と履歴

### 今回の共通条件・由来・測定境界

対象はリモートmainを確認して固定した `29d4c52ce1d1c157ec3823695b4971327c599860` です。PR #522は2026-12-01 11:11:42 UTCに統合済みでした。スキルrevisionは `0d9fdec309cebd7fb38589b6d7cebaf3cefe439f`、汚れなしです。原チェックアウトと別作業worktreeは変更していません。レポートは既存PR #521の更新で、リリース検証やタグ作成ではありません。

通常アプリ `com.haishinkit.app` のarm64-v8a debugを新規ビルドしました。R8・resource shrink有効、debuggable=false、ABI指定によるtestOnly=trueで導入しました。APK SHA-256: `344e662dded9201ab00003e3a5b82d6e75794f1f6482b1c6716cf2e2c57f5497`。JDK 21.0.10、NDK 28.2.13676358。初回は新規worktreeの未取得Vulkanサブモジュールでビルド失敗し、固定依存取得後に成功しました。

実機はPixel 8（shiba_beta）、Android 17 / API 37、build DP11.261030.003、arm64-v8a、Androidユーザー0、OpenGL・SDRです。対象serialを毎回指定し、完全serialは非公開記録へ保存しました。カメラ・マイク権限は未許可のままです。MediaMTX v1.21.4を今回専用プロセスでLANへbindし、FFmpeg/FFprobe 9.1を使いました。OBSの設定・プロセスは変更していません。

通常サンプルの録画MP4 SHA-256: `a47564503fa60b615efcfe20e555cfd450d2708ef2a55a535746d5862f1786e0`。映像612枚・異なるハッシュ612個、H.264 Baseline L3.1・1280×720、映像20.4034秒、AAC-LC 48 kHz stereo・PCM20.373333秒でした。録画指定は既定640 kbps、配信指定は3109 kbpsです。完全1秒窓20個が合格し、最小RMSはL0.140212/R0.140077、最小トーン比率L0.986693/R0.983666でした。AAC隣接PTS最大21.334 ms・50 ms以上0・後退0、映像最大33.511 ms・後退0です。独立RTMP/SRT送信はこの合格素材をcopy（録画指定640 kbps）、WHIP送信はlibx264 Baseline・3 Mbps・g60/bf0とlibopus 128 kbpsへ再エンコードしました。ループ境界の番号リセットを通信上の逆戻りやライブ時計とみなしません。

既存Swift素材 `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1` も60完全窓、AAC最大21.334 msで再検証しましたが、今回のAndroid受信の代替素材としては使っていません。前回Android録画のPTS欠落は別ファイル・別実測として残し、今回の成功から原因や修正を断定しません。

SDK受信の映像・PCM観測点はMediaLinkのスケジューリング前です。起動時間は接続前に作る計測インスタンスからの初回callbackで、connect戻り時点からではありません。FPSは観測spanからのcallback平均、総枚数とは別です。最大callback間隔は画面フリーズ数ではありません。Mac−端末の時計差は -2808.3 to -2772.5 ms; midpoint uncertainty 23.4–49.1 ms。全方式でライブwall-clockの対応を確立していないため、一方向遅延・実表示・実音・音ズレはnullです。

新規一次試行の判定別集計: `{"Cloudflare Stream":{"Unverified":1,"OK":7},"MediaMTX":{"OK":12}}`。準備、USB補足、外部ツール無効試行、鮮度未確認HLSは別集計です。H.265/HEVC、AV1、VP8/VP9、Enhanced RTMP Opus、Bフレーム、HLGは今回の実機サンプル試験では未確認で、過去版の成功を繰り上げません。

<a href="reports/pixel8-main-2026-12-01-measurements.json">秘匿済みの全試行・素材・環境・時計差</a>。接続先、鍵、生ログ、PCM、録画は公開資料へ含めません。

![通常サンプルの受信callback計測。実表示遅延ではありません。](reports/pixel8-main-startup-and-gaps.png)

図はSDK受信callbackの起動・最大間隔・完全トーン窓のみを表示します。一方向遅延や未計測値の図は作りません。

### 以前の共通条件と履歴





#### main／実機測定の共通条件（865af431）

この実機測定は、専用の試験入口と別の受信実装で測った以前のmainの結果です。SDK間・ホスト型サービスの証拠として保持し、上の通常Androidサンプルの受信検証に代用しません。

**別集計のmain候補・リリースタグなし・実測日2026年12月1日（日本時間）。**

- **動作確認：** MediaMTXとCloudflareのこの測定版のサービス別表でOKの経路は、進行する動画と非無音のステレオ復号PCMを確認しました。Main/BとHEVC/Bの出力順比較は別判定です。動画・PCM runnerの条件は28配信ケース中27件が通過しました。この件数は出力順の合格数ではありません。
- **必要な設定：** 720p30、約3Mbps、keyframe 2秒、48kHz stereo。RTMP/SRTはAAC-LC、WHIPはOpusです。最大B枚数の指定と実際のB生成を区別します。Swift受信バッファは受信側の比較条件で、Android配信側の必須設定とはしません。
- **確認範囲：** 中央トーン検査が通過した受信2件で、追加の全1秒区間トーン継続検査がNGでした。詳細と素材単体の対照検査を後述します。実表示・実音・再生時計・体感A/V同期は未測定です。SDK内部の圧縮受信映像Codec／profileとWebRTC payload対応は未確認で、音声converter入力形式は別に記録しています。再試行を省略しません。

**OK**は動画・PCMと、ローカルでは番号・PTS逆戻りゼロの条件を満たします。実施して条件を満たさないものは**NG**、証拠が不足するものは**未確認**、範囲外は**対象外**です。動画・PCMのrunner判定と出力順判定を分け、再試行が成功しても初回の不成功を保持します。



- Android SDK `865af43130d6f6553a5344c450ad02a61de0b522`、Swift受信 `bde6935286572c24ffb986661c8cb3e42d8b3418`。Pixel 8、Android 17/API37（DP11.261030.003）。arm64 Mac、macOS 27.2.1（26B131）、固定Xcode 27.2（27B52）。試験アプリのtargetSdkは28、Cloudflare Baseline RTMPS初回のみ37です。MediaMTX v1.21.4は同一LAN。Cloudflare稼働版は取得不能。FFmpeg 9.0.2。
- 共通Swift製60秒SDR素材SHA-256 `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`、生成版 `578c0aa845e1eaf98fa3d1e7c6ebc35506eaae4c`。素材は既存のものを照合して利用し、この版の数値は今回の新規実測だけです。旧Pixel 5aレポートは不足項目の参考閲覧のみで、数値を流用していません。
- 配信最大60秒、SDK受信要求35秒、HLS30秒、ケース判定上限90秒。SDKは900枚・900マーカー・実動画30秒以上、HLSは810枚・810マーカーと左右トーンを要求します。送信の完了と終了時接続も必要です。ローカルの出力順はrunnerの動画・PCM条件に加えて別判定します。
- 動作中MediaCodec出力形式・AVC SPSを診断し、所有権・呼出しを変えずに転送する試験側リスナーでAVC I/P/Bを数えます。この診断負荷を含みます。AVCカウンターは配信3秒後から採取し、独立読出しは約5秒、直接採取は配信Session全体を対象とします。HEVCのB生成は圧縮データの独立読出しで確認し、AVCカウンターを流用しません。読出し側のpacket時刻は送信元のネイティブDTS／直接採取ではありません。
- Swift映像の観測点はMediaLink後のStreamOutputです。AudioPlayerは接続していません。callbackから再生ヘッド・実表示・実音を推定しません。
- 遅延はAndroid実行時マーカー→Swift復号callback、HLSではFFmpeg RGB出力までです。各完了ケース前後のADB midpoint時計補正と保守的誤差を記録します。時刻分解能1ms。callback間隔やHLS segment到着を実画面フリーズへ読み替えず、初回映像・音声時刻差を再生中A/V同期としません。
- 48kHz stereo PCMの中央1秒を左440Hz／右880Hzで検査し、完全な1秒区間ごとの継続検査も別に行います。末尾の部分区間は除外します。実音・PTS連続性・欠落監査・体感同期の代用ではありません。不成功の受信要求もPCMがあれば検査し、データへ残します。

##### 起動要求と音声証拠

追加の全1秒区間PCM検査は、事前の受け入れ条件である中央1秒検査とは別です。ローカルBaseline WHIPのPCMファイル23〜24秒で右のトーン成分比0.2052（RMS 0.06494）、HEVC+B/SRT・Swift受信300msの11〜12秒で0.2332（RMS 0.05618）となり、成分比の閾値0.25を下回りました。RMSは閾値0.005以上で、観測された無音ではなくスペクトル検査の未達です。Baseline WHIPの再配信は追加検査も通過しました。共通素材単体をAAC復号した対照は完全な1秒区間60件すべて通過しました。送信・伝送・受信・計測の寄与は分離できておらず、原因未特定です。SDKを修正済みとはしていません。最小値・閾値・不合格区間も数値資料へ保持します。

解析窓が0件のPCM検査は判定不能で、実測トーンの閾値未達とは区別します。受信要求の失敗と数値資料の元のフラグは保持します。

28配信ケースに受信要求36件が含まれ、複数回要求したケースは7件です。失敗・観測不足も全件保存しています。起動時間は各受信要求からで、送信接続時間とは別です。HLS音声は初回PCMファイル書込み、SDK音声は初回復号callbackです。表のPCM欄は秒数／中央トーン検査／継続検査を示します。

| Route / attempt | Runner pass | Publish connect ms | First video ms | First audio ms | PCM seconds / central tone / continuity |
|---|---|---:|---:|---:|---|
| cloud-baseline-rtmps-1 / 1 | true | 968.2 | 4805.6 | 4813.2 | 30.0 / true / true |
| local-baseline-rtmp-2 / 1 | false | 245.4 | — | — | 0.0 / 未確認 / 判定不能（PCMなし） |
| local-baseline-rtmp-2 / 2 | true | 245.4 | 218.4 | 216.1 | 35.2 / true / true |
| local-baseline-srt-1 / 1 | true | 209.1 | 2110.5 | 170.9 | 35.3 / true / true |
| local-baseline-srt-2 / 1 | true | 156.3 | 1715.3 | 157.6 | 34.9 / true / true |
| local-baseline-whip-1 / 1 | true | 315.3 | 1888.6 | 178.6 | 37.3 / true / false |
| local-baseline-whip-2 / 1 | true | 411.8 | 1865.7 | 143.8 | 38.3 / true / true |
| local-main-no-b-rtmp / 1 | false | 259.1 | — | — | 0.0 / 未確認 / 判定不能（PCMなし） |
| local-main-no-b-rtmp / 2 | true | 259.1 | 1293.3 | 26.8 | 35.4 / true / true |
| local-main-b-rtmp / 1 | false | 254.5 | — | — | 0.0 / 未確認 / 判定不能（PCMなし） |
| local-main-b-rtmp / 2 | true | 254.5 | 1555.5 | 35.0 | 35.3 / true / true |
| local-hevc-no-b-srt / 1 | true | 214.5 | 2138.8 | 153.0 | 35.3 / true / true |
| local-hevc-b-srt / 1 | true | 242.2 | 2176.8 | 176.9 | 35.0 / true / true |
| cloud-baseline-srt-1 / 1 | true | 843.9 | 5387.4 | 5394.4 | 30.0 / true / true |
| cloud-baseline-whip-1 / 1 | true | 1446.9 | 1868.7 | 1226.8 | 37.1 / true / true |
| cloud-main-no-b-rtmps / 1 | true | 788.9 | 5818.0 | 5826.8 | 30.0 / true / true |
| cloud-main-b-rtmps / 1 | false | 448.2 | 2829.4 | 2836.7 | 29.9 / true / true |
| cloud-main-b-rtmps / 2 | true | 448.2 | 1645.1 | 1653.6 | 30.0 / true / true |
| local-baseline-rtmp-3 / 1 | true | 202.6 | 1968.4 | 31.0 | 35.2 / true / true |
| local-main-b-rtmp-buffer300 / 1 | true | 232.2 | 2279.1 | 22.0 | 35.2 / true / true |
| local-hevc-b-srt-buffer300 / 1 | true | 166.8 | 2358.5 | 156.7 | 35.3 / true / false |
| local-hevc-no-b-rtmp / 1 | true | 292.3 | 1885.3 | 38.4 | 35.1 / true / true |
| local-hevc-b-rtmp / 1 | true | 324.9 | 1927.3 | 41.1 | 35.1 / true / true |
| local-hevc-b-rtmp-buffer300 / 1 | true | 259.6 | 2203.2 | 26.5 | 35.1 / true / true |
| local-main-no-b-srt / 1 | true | 223.0 | 2142.5 | 164.6 | 35.1 / true / true |
| local-main-b-srt / 1 | true | 203.6 | 2064.5 | 168.4 | 35.1 / true / true |
| cloud-baseline-rtmps-2 / 1 | true | 598.5 | 5587.7 | 5596.2 | 30.0 / true / true |
| cloud-baseline-srt-2 / 1 | false | 434.6 | 2311.8 | 2319.6 | 30.0 / true / true |
| cloud-baseline-srt-2 / 2 | true | 434.6 | 1802.3 | 1811.6 | 28.0 / true / true |
| cloud-baseline-whip-2 / 1 | true | 1561.8 | 1881.3 | 1104.5 | 37.2 / true / true |
| cloud-main-no-b-srt / 1 | false | 391.4 | — | — | — / nil / nil |
| cloud-main-no-b-srt / 2 | true | 391.4 | 2995.8 | 3005.0 | 30.0 / true / true |
| cloud-main-b-srt / 1 | false | 501.8 | 2850.5 | 2857.9 | 28.0 / true / true |
| cloud-main-b-srt / 2 | false | 501.8 | 2419.6 | 2427.5 | 16.0 / true / true |
| cloud-main-b-srt / 3 | Unverified | 501.8 | — | — | — / nil / nil |
| cloud-main-b-srt-fresh-retry / 1 | true | 785.9 | 6172.4 | 6180.1 | 30.0 / true / true |

##### 準備履歴と証拠

追加RTMPケースでは、同じMediaMTXへの透過TCP relayで送信直後の圧縮データを採取しました。診断負荷を含みますが、別のストリーミングサーバーではありません。音声・映像を混ぜたタグ到着順とトラック別DTS順は別で、トラック間の並びだけから不具合とは判定しません。Main/RTMPのバッファ比較にはこの診断経路の差もあるため、遅延差をバッファ単独の効果としません。サーバー読出し側の正規化と区別し、MediaCodecのネイティブDTSを取得したとはしません。

| Case | Video / audio DTS backsteps | All-tag DTS backsteps | CTS min / max ms | Direct compressed B pictures |
|---|---:|---:|---:|---:|
| local-baseline-rtmp-3 | 0 / 0 | 1778 | 0 / 0 | 0 |
| local-main-b-rtmp-buffer300 | 0 / 0 | 0 | 32 / 135 | 1138 |
| local-hevc-no-b-rtmp | 0 / 0 | 379 | 0 / 0 | 0 |
| local-hevc-b-rtmp | 0 / 0 | 0 | 33 / 101 | 869 |
| local-hevc-b-rtmp-buffer300 | 0 / 0 | 0 | 33 / 101 | 869 |

最初のローカルtargetSdk37試行は配信開始前にタイムアウトし、送信完了レポートがありません。準備段階の無効／未完了試行として扱い、SDKの動画NGには数えません。shellのTCPとpingは到達し、その後の試験アプリtargetSdk28ではMediaMTXへ到達しました。target37のLANタイムアウト原因は未特定です。Cloudflare Baseline RTMPS初回はtargetSdk37、以降は28です。SDK本体のソースは変更していません。

元の試験APKはtargetSdk23のためAndroid17が導入を拒否しました。素材生成helperはSwift側の移動前パスを参照するため、ハッシュ照合済み共通素材を使いました。非公開Swift runnerには既存のsetBufferTime公開APIの設定だけを追加しました。FFmpegのSRT入力非対応により、独立したCodec観測は同じMediaMTXパスをRTMP remuxで読みます。いずれも準備・試験ツールの調整で、SDK修正ではありません。

[秘匿済み試行別データ](reports/streaming-0.21.2-main-2026-12-01-measurements.json)は全完了ケース、全受信要求、最大遅延、サンプル数、欠測、Codec／profile、PCM検査を保持します。[原本版と参照資料](reports/streaming-0.21.2-main-2026-12-01-provenance.json)にスキルの版と読んだファイルを記録しています。設定・未加工ログ・PCM・録画・秘密付きplaylistは公開SDKへ含めません。スキル原本SHA `7c630a4510d3b1d9a4343faf76475baec131cb7a`。

##### 次回に必要な確認と比較図

![SDK callback全観測区間。軸は独立しており、実画面のフリーズ回数ではありません。](reports/streaming-main-2026-12-01-callback-intervals.png)

SDK内部の圧縮受信トラック、WHEPの実payload対応、デコーダーのHW／SW選択、送信直後のDTS／CTS、Cloudflare入力側を独立に観測します。Bありだけ起動しない場合の診断には、実LL-HLS設定と同一試行イベントの読取権限が必要です。実画面フリーズと体感A/V同期には画面・スピーカーの観測と同期撮影の準備が必要です。損失・帯域負荷・長時間・別解像度・Twitch・同一インスタンス再利用・回線断復旧は対象外です。候補の実測結果であってリリース検証完了ではありません。

![実行時マーカーから復号出力まで。MediaMTXとCloudflareの軸・観測点を分けています。](reports/streaming-main-2026-12-01-latency.png)

#### 以前の測定版 — 履歴を保持

以下は過去原稿の記録です。旧main `73260a5a`（12 OK）、以前の修正版（18 OK／1 NG）、レビュー後 `f7a63e3e`（8 OK）は、今回の `865af4313` と別集計です。以下の『最新』は当時の原稿だけを指します。送信失敗・再試行・未確認・テスト件数・元の実測日・数値資料・4枚の図を保持し、新しいmainの実測へ数えません。

既存の実測結果を表示し直したもので、この文書更新による接続再試験はありません。先の修正後の測定は**18 OK／1 NG**。BなしRTMPSの初回失敗と再試行成功を別々に残しています。元のmainのBaselineは12 OKで別集計です。過去・途中の診断はこの件数に含めません。

##### 過去の共通条件

- Pixel 8・Android17/API37・OpenGL、受信arm64 Mac・macOS27.2.1。同一LANのMediaMTX1.21.4と既存Cloudflare入力を分けて測定しています。
- 共通Swift製SDR素材・720p30・映像目標3Mbps・keyframe2秒。単純な信号のため実ビットレートは目標を下回る場合があります。RTMP/SRTはAAC-LC・48kHzステレオ・128kbps、WHIPはOpus。復号PCMの左440Hz／右880Hzを確認します。
- 修正後の配信60秒、ローカル受信要求35秒・30秒以上の映像進行が条件、HLSは30秒分。Baselineは配信50秒、SDK受信20秒／HLS15秒。起動で実観測区間が短くなる場合があり、枚数を直接FPS比較に使いません。各ケース90秒上限です。
- SDKの映像観測点はSwiftの`MediaLink`後の`StreamOutput`、音声は復号PCM。`AudioPlayer`は**接続していません**。HLSはRGB/PCM出力で、セグメントの蓄積・追い付き復号を含みます。コールバック間隔は画面フリーズ回数ではありません。
- 実行時マーカー遅延は試行前後のADB中点測定で時計を補正。数値資料に中央値・p95・**最大値**、マーカー数、PCM長、試行別の時計誤差を残しています。初回映像／音声の復号時刻差は体感A/V同期ではありません。
- 修正後の19試行は完全な1秒区間ごとにPCMのRMSと期待周波数成分（±2Hz）も確認し、失敗試行で受信できた音声を含む629区間が通過。末尾の1秒未満は除外。元のmainのBaselineは中央1秒のみの検査です。いずれも実音やパケット欠落監査の代用ではありません。
- 実表示・実音・音声再生時計・体感A/V同期・Android受信・HDR・長時間運転・時刻一周・同一インスタンス再利用・回線断復旧・途中の任意ドロップ／間隔変更・帯域不足は未確認または対象外です。

##### レビュー修正後の共通条件と集計（f7a63e3e）

レビュー対象の実行コード`f7a63e3ea29e475f8b5a2b00adb6f5f9b09b028e`を2026年12月1日に追加測定し、**8/8 OK**でした。通常のPTSの揺れを表現可能な範囲で許容し、音声開始が遅くても未確定時刻を初期の間隔計算へ混ぜない修正です。同じ端末・素材・Codec・配信60秒・観測点を使い、接続とStreamSessionは毎回新規作成。ローカルのSwift受信バッファは300msです。先の19試行とNGは別の証拠として保持し、下のグラフは以前の測定リビジョンのままで、今回の再測定値に読み替えていません。

H.264の6配信全てでAVCのB種別を確認。HEVCはRTMP送信元とSRT読出しの圧縮データでも実際のBフレームを確認しました。合格した受信8回を対象に、完全な1秒区間ごとのPCM検査は追加256区間が通過。実表示・実音・体感A/V同期は未測定です。最新8件を含む数値資料に試行別の時計誤差・最大遅延・要求回数・実Codec・SHAを保持しています。

このリビジョンのローカル検査は共通時計8件、RTMP147件、SRT29件成功・38件スキップ・失敗0。後掲の以前のテスト数は先の測定時点です。

##### 過去の送信診断

元のmain `73260a5a`はMain+Bのローカル各試行で2枚しか復号できませんでした。逆行するPTS差分を符号なしRTMP差分へ書き、CTSも0だったためです。途中のRTMP修正でローカルは改善しましたがCloudflare HLSはHTTP204のままでした。共通時計で初期時刻差を保持しDTS順に送出した後はCloudflareも通過しましたが、内部の拒否理由は確定していません。ツール起動エラーとセグメント期限切れの途中試行を合格例に含めていません。

MediaMTX前のRTMP送信元はAVC/AAC4,599タグとHEVC/AAC4,596タグで、全体のDTS逆行0・トラック別DTS重複0・映像CTS非負。サーバーの読出し正規化とは別の観測です。SRT読出しPESにはPTS/DTSが入り、観測したPCRに逆行はありませんでした。

##### 過去の比較図・出力間隔と証拠

以下の図は過去の測定（`73260a5a`、`3b783c1a`／`864b6eba`）で、最新8件の再測定ではありません。ローカル遅延はSwift出力まで、HLS遅延はFFmpeg復号までです。実画面の遅延は未測定です。

![ローカルSDKとCloudflare HLSの遅延。軸と観測点は別です。](reports/streaming-local-hosted-latency.png)

以下の図は過去の測定（`73260a5a`、`3b783c1a`／`864b6eba`）で、最新8件の再測定ではありません。ローカル遅延はSwift出力まで、HLS遅延はFFmpeg復号までです。実画面の遅延は未測定です。

![追加コーデックのローカル遅延。](reports/streaming-codec-latency.png)

以下の図は過去の測定（`73260a5a`、`3b783c1a`／`864b6eba`）で、最新8件の再測定ではありません。ローカル遅延はSwift出力まで、HLS遅延はFFmpeg復号までです。実画面の遅延は未測定です。

![SDK出力間隔。軸は独立し、画面のフリーズ回数ではありません。](reports/streaming-callback-intervals.png)

破線は30fpsの33.3msです。出力のまとまり・コールバック間隔を表示更新や実音へ読み替えません。映像はHWのc2.exynos.h264.encoder／c2.exynos.hevc.encoder、音声はSWのc2.android.aac.encoder／c2.android.opus.encoder。AVC SPSはBaseline66/31、Main77/31。SwiftデコーダーのHW/SW選択とWHEP実payload／圧縮プロファイルは未確認です。

[秘密情報を除いた試行別データ](https://github.com/HaishinKit/HaishinKit.kt/blob/6193fddc8e1d5ac7a7f5eb8bd6eced86ff01d56f/haishinkit/reports/streaming-0.21.2-measurements.json)に失敗・未測定も保持。修正後`3b783c1ad4c2737f939af0c563ea3e19fc3fbb53`、書式調整後の追加試行・再試行`864b6eba6a5b1467ec058527bd7965160583f1c9`、Baseline`73260a5a67055243613060189d0a2b3ca6f7c67a`、Swift受信`3f209822387d64e404a1998c428402aca77912b8`。共通素材SHA-256：`9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`。ツール・未加工ログ・録画は非公開です。

共通時計テスト6件、RTMP146件成功。SRT28件成功・38件スキップ・失敗0。スキップを成功に数えず実サーバー結果と区別。関連Kotlin書式・Android lint・Dokka・試験APKビルドも通過しています。

##### 次回に確認する項目

WHEPの実payload／圧縮プロファイル、実際のSwiftデコーダー選択、取得可能なCloudflare LL-HLS設定／イベントを優先します。復号出力やサービスの一般仕様から推定して埋めません。実表示・実音・再生時計・体感A/V同期の確認には観測方法を事前に用意します。同一インスタンス再利用・損失・帯域不足は今後の合意した範囲とします。
