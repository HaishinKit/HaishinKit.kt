# 配信互換性

**0.21.2候補・レビュー後 `f7a63e3e`・測定日2026-12-01・リリースタグなし。** 先の修正後の結果は`3b783c1a`／`864b6eba`として区別します。 元のmainのBaseline結果は`73260a5a`として区別します。

- **動作確認：** MediaMTXとCloudflare Streamで下記経路の映像の進行と非無音のステレオPCMを確認しました。CloudflareのRTMPS／SRT・Main+Bは各2回通過。BなしRTMPSも新しい配信での再試行で通過しました。
- **必要な設定：** 対応端末で最大Bフレーム数2を明示します。修正後のRTMP／SRT送信は実測PTSから先読みでDTSを構成します。最終ローカル試験の300msバッファは**Swift受信側**の設定で、遅延が増えます。Android再生APIの確認結果ではありません。既定のBなし配信は維持しています。
- **確認範囲：** 実画面の滑らかさ、スピーカーの実音、体感A/V同期は未測定です。停止・再配信は接続とStreamSessionを作り直し、同一インスタンス再利用・回線断からの自動復旧は未確認です。CloudflareのLL-HLS設定も未確認です。

**OK**はその行で定めた動画・PCMと対象条件での出力順が通過、**NG**は実施して条件を満たさなかった試行、**未確認**は判定材料が不足、**対象外**は今回の範囲外で未実施を表します。受信Codecの識別は動画・PCMの成功と分けます。再試行の成功で初回失敗を消していません。

## MediaMTX

受信側はHaishinKit.swiftです。映像・音声Codec欄はAndroidの配信設定を示し、独立に確認したプロファイルは測定詳細に残しています。元のmainのBaselineと修正後は別リビジョンです。

| 配信プロトコル | 受信プロトコル | 映像Codec | 音声Codec | 結果 | 注記 |
|---|---|---|---|---|---|
| RTMP | RTMP | H.264 Baseline | AAC | OK | 元のmain `73260a5a`。新しい接続で停止・再配信後も確認 |
| SRT | SRT | H.264 Baseline | AAC | OK | 元のmain。新しい接続で停止・再配信後も確認 |
| WHIP | WHEP | H.264 Baseline | Opus | OK | 元のmain。WHEP圧縮プロファイル・payload対応は未確認 |
| RTMP | RTMP | HEVC Main・Bあり | AAC | OK | 修正後。実際のBフレームと送信元データを確認 |
| SRT | SRT | HEVC Main・Bあり | AAC | OK | 修正後。読出しTSで実際のBフレームを確認 |

### Bフレームと再生バッファ

受信側はHaishinKit.swift、音声はAACです。バッファ欄はSwift側の設定で、SRTソケットlatencyとは別です。元のmainの送信不具合は過去の診断に残し、バッファ0との比較試験とは扱いません。

| 配信プロトコル | 受信プロトコル | 映像Codec・条件 | 再生バッファ | 結果 | 注記 |
|---|---|---|---:|---|---|
| RTMP | RTMP | H.264 Main・Bなし | 300ms | OK | 修正後。既定の送信経路 |
| SRT | SRT | H.264 Main・Bなし | 300ms | OK | 修正後。既定の送信経路 |
| RTMP | RTMP | H.264 Main・Bあり | 300ms | OK | 実際のBあり。新しい接続で停止・再配信後も確認 |
| SRT | SRT | H.264 Main・Bあり | 300ms | OK | 実際のBあり。新しい接続で停止・再配信後も確認 |
| RTMP | RTMP | HEVC Main・Bあり | 300ms | OK | 送信元観測を挟んだ再配信も確認 |
| SRT | SRT | HEVC Main・Bあり | 300ms | OK | 1試行。HEVC/SRTの再配信は未確認 |

## Cloudflare Stream

Codecの矢印は**配信設定 → 受信側で独立に確認したCodec**です。HLSはFFmpeg復号、WHEPはSDK出力です。送信元SPSは確認しましたが、サービス入力そのものは独立に採取していません。視聴出力のプロファイルを入力値として流用していません。

| 配信プロトコル | 受信プロトコル | 映像Codec：配信→受信 | 音声Codec：配信→受信 | 受信側 | 結果 | 注記 |
|---|---|---|---|---|---|---|
| RTMPS | HLS | H.264 Baseline → H.264 High | AAC → AAC-LC | FFmpeg | OK | 元のmain。新しい接続で停止・再配信後も確認 |
| SRT | HLS | H.264 Baseline → H.264 High | AAC → AAC-LC | FFmpeg | OK | 元のmain。新しい接続で停止・再配信後も確認 |
| WHIP | WHEP | H.264 → 未確認 | Opus → 未確認 | HaishinKit | OK | 元のmain。動画・PCMは通過。圧縮payload対応は未確認 |
| RTMPS | HLS | H.264 Main・Bなし → H.264 High | AAC → AAC-LC | FFmpeg | OK | 再試行で通過。デバッグ統計の競合は#520で修正済み |
| SRT | HLS | H.264 Main・Bなし → H.264 High | AAC → AAC-LC | FFmpeg | OK | 修正後 |
| RTMPS | HLS | H.264 Main・Bあり → H.264 High | AAC → AAC-LC | FFmpeg | OK | 修正後。両配信とも最初の受信要求で通過 |
| SRT | HLS | H.264 Main・Bあり → H.264 High | AAC → AAC-LC | FFmpeg | OK | 修正後。両配信とも最初の受信要求で通過 |

選択したHLS出力はH.264 High・720p／AAC-LC・48kHzステレオ。CloudflareのHEVCは未試験です。入力・録画・低遅延設定は変更していません。CloudflareはLL-HLS有効時のBフレームを非対応としています（[公式説明](https://developers.cloudflare.com/changelog/post/2026-11-19-ll-hls-b-frame-warning/)）。成功は現在の試験入力での結果で、LL-HLSのB対応の根拠ではありません。

## 測定詳細

既存の実測結果を表示し直したもので、この文書更新による接続再試験はありません。先の修正後の測定は**18 OK／1 NG**。BなしRTMPSの初回失敗と再試行成功を別々に残しています。元のmainのBaselineは12 OKで別集計です。過去・途中の診断はこの件数に含めません。

### 条件と制約

- Pixel 8・Android17/API37・OpenGL、受信arm64 Mac・macOS27.2.1。同一LANのMediaMTX1.21.4と既存Cloudflare入力を分けて測定しています。
- 共通Swift製SDR素材・720p30・映像目標3Mbps・keyframe2秒。単純な信号のため実ビットレートは目標を下回る場合があります。RTMP/SRTはAAC-LC・48kHzステレオ・128kbps、WHIPはOpus。復号PCMの左440Hz／右880Hzを確認します。
- 修正後の配信60秒、ローカル受信要求35秒・30秒以上の映像進行が条件、HLSは30秒分。Baselineは配信50秒、SDK受信20秒／HLS15秒。起動で実観測区間が短くなる場合があり、枚数を直接FPS比較に使いません。各ケース90秒上限です。
- SDKの映像観測点はSwiftの`MediaLink`後の`StreamOutput`、音声は復号PCM。`AudioPlayer`は**接続していません**。HLSはRGB/PCM出力で、セグメントの蓄積・追い付き復号を含みます。コールバック間隔は画面フリーズ回数ではありません。
- 実行時マーカー遅延は試行前後のADB中点測定で時計を補正。数値資料に中央値・p95・**最大値**、マーカー数、PCM長、試行別の時計誤差を残しています。初回映像／音声の復号時刻差は体感A/V同期ではありません。
- 修正後の19試行は完全な1秒区間ごとにPCMのRMSと期待周波数成分（±2Hz）も確認し、失敗試行で受信できた音声を含む629区間が通過。末尾の1秒未満は除外。元のmainのBaselineは中央1秒のみの検査です。いずれも実音やパケット欠落監査の代用ではありません。
- 実表示・実音・音声再生時計・体感A/V同期・Android受信・HDR・長時間運転・時刻一周・同一インスタンス再利用・回線断復旧・途中の任意ドロップ／間隔変更・帯域不足は未確認または対象外です。

### レビュー修正後の送信確認

レビュー対象の実行コード`f7a63e3ea29e475f8b5a2b00adb6f5f9b09b028e`を2026年12月1日に追加測定し、**8/8 OK**でした。通常のPTSの揺れを表現可能な範囲で許容し、音声開始が遅くても未確定時刻を初期の間隔計算へ混ぜない修正です。同じ端末・素材・Codec・配信60秒・観測点を使い、接続とStreamSessionは毎回新規作成。ローカルのSwift受信バッファは300msです。先の19試行とNGは別の証拠として保持し、下のグラフは以前の測定リビジョンのままで、今回の再測定値に読み替えていません。

MediaMTX：

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| local-rtmps-avc-b1-review | OK | 993 | 0 / 0 | 563.1 / 585.1 |
| local-rtmps-hevc-b2-review | OK | 994 | 0 / 0 | 615.0 / 620.5 |
| local-srt-avc-b1-review | OK | 988 | 0 / 0 | 860.6 / 864.5 |
| local-srt-hevc-b2-review | OK | 981 | 0 / 0 | 888.8 / 896.6 |

Cloudflare Stream（配信H.264/AAC、HLS出力H.264 High/AAC-LC）：

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| cloudflare-rtmps-avc-b1-review | OK | 898 | 0 / — | 9171.8 / 14227.0 |
| cloudflare-rtmps-avc-b2-review | OK | 899 | 0 / — | 9169.7 / 13959.8 |
| cloudflare-srt-avc-b1-review | OK | 899 | 0 / — | 9137.2 / 27244.4 |
| cloudflare-srt-avc-b2-review | OK | 840 | 0 / — | 9169.6 / 27390.6 |

H.264の6配信全てでAVCのB種別を確認。HEVCはRTMP送信元とSRT読出しの圧縮データでも実際のBフレームを確認しました。完全な1秒区間ごとのPCM検査は追加256区間が通過。実表示・実音・体感A/V同期は未測定です。数値資料に試行別の時計誤差・最大遅延・要求回数・実Codec・SHAを保持しています。

このリビジョンのローカル検査は共通時計8件、RTMP147件、SRT29件成功・38件スキップ・失敗0。後掲の以前のテスト数は先の測定時点です。

### ローカル基本3方式と再配信

元のmain `73260a5a`、Baseline／Bなし。新しい接続で測定しています。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| local-rtmps-1 | OK | 603 | 0 / 0 | 178.3 / 183.2 |
| local-rtmps-2 | OK | 578 | 0 / 0 | 193.7 / 199.6 |
| local-srt-1 | OK | 565 | 0 / 0 | 493.5 / 497.0 |
| local-srt-2 | OK | 568 | 0 / 0 | 480.6 / 498.1 |
| local-whip-1 | OK | 603 | 0 / 0 | 231.1 / 235.7 |
| local-whip-2 | OK | 574 | 0 / 0 | 240.5 / 244.7 |

### 追加コーデック

修正後のHEVC Main+B／AACと、AVC送信元観測の追加試行です。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| local-rtmps-avc-b2-extra | OK | 994 | 0 / 0 | 607.3 / 611.1 |
| local-rtmps-hevc-b2-extra | OK | 988 | 0 / 0 | 606.0 / 610.6 |
| local-rtmps-hevc-b2-proxy-extra | OK | 992 | 0 / 0 | 590.0 / 606.7 |
| local-srt-hevc-b2-extra | OK | 988 | 0 / 0 | 896.0 / 913.4 |

HEVCは読出しTSとRTMP送信元からMain・level3.1・720pと実際のBフレームを独立に確認しました。初回HEVC RTMPのFFprobe購読は音声のみ観測し、後の送信元採取で映像メタデータを補っています。Swiftは両試行で動画・PCMを復号。HEVC/SRT再配信の確認結果ではありません。

### Bフレームと300msバッファ

下表は修正後のAndroid送信と300msのSwift受信バッファです。この送信リビジョンではバッファ0の比較試験をしていないため、バッファ単独の効果を示す表ではありません。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| local-rtmps-main-b0-1 | OK | 987 | 0 / 0 | 478.1 / 494.4 |
| local-rtmps-main-b2-1-input15 | OK | 493 | 0 / 0 | 735.4 / 741.2 |
| local-rtmps-main-b2-1-input60 | OK | 2048 | 0 / 0 | 536.4 / 546.2 |
| local-rtmps-main-b2-1 | OK | 993 | 0 / 0 | 658.5 / 664.2 |
| local-rtmps-main-b2-2 | OK | 997 | 0 / 0 | 620.8 / 634.9 |
| local-srt-main-b0-1 | OK | 994 | 0 / 0 | 788.1 / 792.4 |
| local-srt-main-b2-1 | OK | 994 | 0 / 0 | 911.4 / 916.8 |
| local-srt-main-b2-2 | OK | 989 | 0 / 0 | 932.0 / 935.6 |

実入力15/60fps・エンコーダー設定30fpsの時計負荷試験も通過。60fpsではMain4.0指定でも端末出力はAVC level3.1で、レベル適合性の試験ではありません。MediaCodecはPTSのみを返し、構成したDTSはエンコーダー内部から取得した値ではありません。初期蓄積・先読みで遅延が増え、停止時の未送出先読みは破棄します。

![Bフレームの先頭100出力。注記は各試行の全区間です。](reports/streaming-main-frame-order.png)

### Cloudflare：試行別の数値

元のmainのBaselineと修正後のMainを条件別に表示。各リビジョンは数値資料に残しています。

| 経路・条件 | 結果 | 映像枚数 | 番号／PTS逆戻り | 遅延 中央値／p95 ms |
|---|---|---:|---:|---:|
| cloudflare-rtmps-1 | OK | 329 | 0 / — | 23437.0 / 25892.6 |
| cloudflare-rtmps-2 | OK | 390 | 0 / — | 20474.8 / 24712.0 |
| cloudflare-srt-1 | OK | 448 | 0 / — | 9569.4 / 13894.9 |
| cloudflare-srt-2 | OK | 448 | 0 / — | 10006.0 / 13549.6 |
| cloudflare-whip-1 | OK | 590 | 0 / 0 | 215.3 / 232.0 |
| cloudflare-whip-2 | OK | 564 | 0 / 0 | 249.6 / 253.2 |
| cloudflare-rtmps-main-b0-1 | NG | 899 | 0 / — | 9174.3 / 13554.8 |
| cloudflare-rtmps-main-b0-2 | OK | 899 | 0 / — | 9297.5 / 13656.7 |
| cloudflare-rtmps-main-b2-1 | OK | 899 | 0 / — | 8929.6 / 13624.7 |
| cloudflare-rtmps-main-b2-2 | OK | 900 | 0 / — | 9045.8 / 13738.9 |
| cloudflare-srt-main-b0-1 | OK | 899 | 0 / — | 8327.7 / 11334.0 |
| cloudflare-srt-main-b2-1 | OK | 899 | 0 / — | 9023.2 / 13439.2 |
| cloudflare-srt-main-b2-2 | OK | 899 | 0 / — | 9106.2 / 12557.2 |

BなしRTMPSの条件判定は、再試行の成功に基づき**OK**です。修正前の履歴として、初回は899枚と左右PCMを受信した後、デバッグ統計`FrameTracker`の集計／リセット競合でクラッシュしました。この試行のNGは数値資料に保持しています。競合は[PR #520](https://github.com/HaishinKit/HaishinKit.kt/pull/520)で修正済みで、回帰テストとCIも通過しました。この修正は測定コードには含まれず、修正自体の実機確認とは区別しています。Main+Bは全て最初の受信要求で通過しました。HLSのPTS順序は未測定で0回とはせず、SDKのRTMP再生順序の証拠にはしません。

![ローカルSDKとCloudflare HLSの遅延。軸と観測点は別です。](reports/streaming-local-hosted-latency.png)

![追加コーデックのローカル遅延。](reports/streaming-codec-latency.png)

### 過去の送信診断

元のmain `73260a5a`はMain+Bのローカル各試行で2枚しか復号できませんでした。逆行するPTS差分を符号なしRTMP差分へ書き、CTSも0だったためです。途中のRTMP修正でローカルは改善しましたがCloudflare HLSはHTTP204のままでした。共通時計で初期時刻差を保持しDTS順に送出した後はCloudflareも通過しましたが、内部の拒否理由は確定していません。ツール起動エラーとセグメント期限切れの途中試行を合格例に含めていません。

MediaMTX前のRTMP送信元はAVC/AAC4,599タグとHEVC/AAC4,596タグで、全体のDTS逆行0・トラック別DTS重複0・映像CTS非負。サーバーの読出し正規化とは別の観測です。SRT読出しPESにはPTS/DTSが入り、観測したPCRに逆行はありませんでした。

### 出力間隔と証拠

![SDK出力間隔。軸は独立し、画面のフリーズ回数ではありません。](reports/streaming-callback-intervals.png)

破線は30fpsの33.3msです。出力のまとまり・コールバック間隔を表示更新や実音へ読み替えません。映像はHWのc2.exynos.h264.encoder／c2.exynos.hevc.encoder、音声はSWのc2.android.aac.encoder／c2.android.opus.encoder。AVC SPSはBaseline66/31、Main77/31。SwiftデコーダーのHW/SW選択とWHEP実payload／圧縮プロファイルは未確認です。

[秘密情報を除いた試行別データ](https://github.com/HaishinKit/HaishinKit.kt/blob/6193fddc8e1d5ac7a7f5eb8bd6eced86ff01d56f/haishinkit/reports/streaming-0.21.2-measurements.json)に失敗・未測定も保持。修正後`3b783c1ad4c2737f939af0c563ea3e19fc3fbb53`、書式調整後の追加試行・再試行`864b6eba6a5b1467ec058527bd7965160583f1c9`、Baseline`73260a5a67055243613060189d0a2b3ca6f7c67a`、Swift受信`3f209822387d64e404a1998c428402aca77912b8`。共通素材SHA-256：`9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`。ツール・未加工ログ・録画は非公開です。

共通時計テスト6件、RTMP146件成功。SRT28件成功・38件スキップ・失敗0。スキップを成功に数えず実サーバー結果と区別。関連Kotlin書式・Android lint・Dokka・試験APKビルドも通過しています。

### 次回に確認する項目

WHEPの実payload／圧縮プロファイル、実際のSwiftデコーダー選択、取得可能なCloudflare LL-HLS設定／イベントを優先します。復号出力やサービスの一般仕様から推定して埋めません。実表示・実音・再生時計・体感A/V同期の確認には観測方法を事前に用意します。同一インスタンス再利用・損失・帯域不足は今後の合意した範囲とします。
