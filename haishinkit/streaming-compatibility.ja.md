# HaishinKit for Android：配信サービス接続検証

**対象：0.21.2リリース候補 · タグ未作成 · 試験日：2026年12月1日（日本時間）**。開発候補の検証で、公開済みタグの検証ではありません。

RTMP/SRTで、Main Profileの実際のBフレームを含む配信を確認しました。MediaCodecから取得できるのはPTSだけです。修正では実測PTSの先読みからDTSを構成し、音声・映像の初期時刻差を保持してDTS順に送出します。エンコーダー内部のDTSを取得したわけではありません。既定のBフレームなしは維持しています。

共通Swift素材に実行時マーカーを重畳。SDR・720p30・映像目標3Mbps・キーフレーム2秒、AAC-LC・48kHzステレオ・128kbps（左440Hz／右880Hz）。Main+Bは最大Bフレーム2を明示し、AVCスライスのB種別を実測しています。単純な信号のため実ビットレートは設定値を下回ります。

## MediaMTX

同一LANのMediaMTX 1.21.4を経由し、Mac上のSwift SDKで復号。受信バッファ300ms、配信60秒、受信要求35秒。30秒以上の映像進行・有効マーカー・左右のPCM成分を合格条件にしています。括弧内は復号フレーム数で、欠落率ではありません。

| Publish → receive | Main+B: first / restart | Main, B=0 |
|---|---|---|
| RTMP → RTMP | OK (993) / OK (997) | OK (987) |
| SRT → SRT | OK (994) / OK (989) | OK (994) |

初回RTMP/SRTの圧縮データからH.264 Main・level 3.1・720p、Bフレーム、AAC-LC・48kHzステレオ、逆行・重複のない映像DTS、非負のCTSを確認しました。SRTのPESにはPTSとDTSが入ります。採取点はMediaMTX受信出力であり、送信元の入口そのものではありません。

追加のHEVC Main+B／AAC：RTMP→RTMP OK (988)、送信元観測を挟んだ再配信 OK (992)、SRT→SRT OK (988)。RTMP送信元とSRT受信出力の圧縮データでHEVC Main・level3.1・720pと実際のBフレームを確認しました。初回RTMPのFFprobe購読では音声しか観測できず、後の送信元採取で映像メタデータを補いました。Swift SDKでは両RTMP試行とも映像・音声を復号できています。CloudflareのHEVCは未試験です。

MediaMTXより前のRTMP送信元データはAVC/AAC4,599タグ、HEVC/AAC4,596タグ。両方とも音声・映像を合わせたDTS逆行0、トラック別DTS重複0、映像CTS非負を確認しました。上記サーバー出力の観測とは測定点が異なります。

## Cloudflare Stream

RTMPS/SRT入力をHLSで受信し、FFmpeg 9.0.2で30秒分の映像・PCMを復号。ケースごと90秒上限、設定や録画・低遅延設定は変更していません。

| Publish → receive | Main+B: first / restart | Main, B=0 |
|---|---|---|
| RTMPS → HLS | OK (899) / OK (900) | Failed (899); retry OK (899) |
| SRT → HLS | OK (899) / OK (899) | OK (899) |

選択した720p HLSはH.264 High／AAC-LC・48kHzステレオ。これはサービス出力で、配信入力側の確認値とは区別します。送信エンコーダーのSPSはMain・level 3.1です。Low-Latency HLSの設定とサービス側イベントは未確認です。CloudflareはLL-HLS有効時のBフレームを非対応としているため、成功した結果をLL-HLS対応の根拠にしていません（[公式説明](https://developers.cloudflare.com/changelog/post/2026-11-19-ll-hls-b-frame-warning/)）。

BフレームなしRTMPSの初回は899フレームと左右PCMを受信しましたが、既存のデバッグ統計FrameTrackerの集計とリセットが競合し、送信側終了レポートを返す前にクラッシュしました。この試行は失敗として残し、再試行を別記しています。別PR #520で修正しており、ここで測定したコードには含めていません。元の実装で失敗し、修正後に通過する回帰テストで検証し、この別修正の実機確認は未実施です。

## 元のmainに対するBaseline確認

`73260a5a`のBaseline／Bフレームなしは以下の各2試行を通過。配信50秒、SDK受信要求20秒、HLS要求15秒。WHIPのみ音声Opusです。今回の修正後の結果と混同していません。

| Publish → receive | First / restart: decoded video frames |
|---|---|
| local-rtmps | OK (603) / OK (578) |
| local-srt | OK (565) / OK (568) |
| local-whip | OK (603) / OK (574) |
| cloudflare-rtmps | OK (329) / OK (390) |
| cloudflare-srt | OK (448) / OK (448) |
| cloudflare-whip | OK (590) / OK (564) |
映像はハードウェアc2.exynos.h264.encoder、AACはソフトウェアc2.android.aac.encoder、Opusはソフトウェアc2.android.opus.encoder。Baseline試験のSPSはprofile_idc66／level_idc31。WHEPの実payload対応・圧縮プロファイル、SwiftデコーダーのHW/SW選択は診断情報を取得できず未測定です。

## 不具合と測定の限界

元のmainはMain+BでPTSの逆行を符号なしRTMP差分に使い、CTSも0だったため、ローカルの各試行で映像は2フレームしか復号できませんでした。途中の修正でローカルは改善しましたがCloudflareのHLSはHTTP204のままでした。共通時計・DTS順の音声映像送出を追加した後の結果は上表です。Cloudflare内部での拒否理由は確定していません。途中の観測ツールの起動エラーやセグメント期限切れは最終合格例に含めていません。

実入力15/60fps・エンコーダー設定30fpsの時計負荷試験は数値資料に別記しています。60fpsではMain4.0指定でも端末SPSはlevel3.1のため、時計処理の試験でありAVCレベル適合性の確認ではありません。途中のドロップ・急な間隔変更・帯域不足・長時間運転は対象外です。

測定点はSDKの復号コールバックまたはRGB/PCM出力まで。実画面・スピーカー・音声再生時計・知覚上のA/V同期・表示フリーズは未測定です。HLSのセグメント到着間隔を実表示の停止回数とみなしていません。遅延はマーカー付与から復号までで、ADB時計補正の推定誤差を併記。初回映像と音声の復号時刻差を音ズレの精度に読み替えていません。再配信は接続・Sessionを新規作成し、同一インスタンス再利用・回線断復旧は未検証です。Android受信・HDR・明示されていないコーデックは未確認です。

## 再現情報

PCMは完全な1秒区間ごとにRMSと左右の期待周波数成分（±2Hz探索）も確認。末尾の1秒未満は除外しています。スピーカー出力や知覚上の同期の検査ではありません。

- 実行コード：`3b783c1ad4c2737f939af0c563ea3e19fc3fbb53`。追加HEVC・送信元観測・再試行は書式調整のみの`864b6eba6a5b1467ec058527bd7965160583f1c9`。試行別の実測リビジョンは数値資料に記録しています。
- Pixel 8／Android17・API37／OpenGL、受信arm64 Mac・macOS27.2.1、Swift `3f209822387d64e404a1998c428402aca77912b8`。
- 素材SHA-256：`9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`。非公開スキル原本eb41436、追加計測は数値資料に記録。
- 共通時計テスト6件、RTMP146件成功。SRT28件成功・38件スキップ、失敗0。スキップを成功に数えず、実サーバー結果と分けています。Kotlin書式・関連Android lint・Dokka・試験APKビルド通過。
- 秘匿済み数値：`haishinkit/reports/streaming-0.21.2-measurements.json`。生ログ・録画・接続先・認証情報は公開対象外。

| Trial | Frames / markers | PTS / marker backsteps | PCM s | Marker-to-decode p50 / p95 / max ms | Clock error ms |
|---|---:|---:|---:|---:|---:|
| cloudflare-rtmps-main-b0-1 | 899 / 899 | unmeasured / 0 | 30.0 | 9174.3 / 13554.8 / 14335.7 | ±59.0 |
| cloudflare-rtmps-main-b0-2 | 899 / 899 | unmeasured / 0 | 30.0 | 9297.5 / 13656.7 / 14897.8 | ±48.7 |
| cloudflare-rtmps-main-b2-1 | 899 / 899 | unmeasured / 0 | 30.0 | 8929.6 / 13624.7 / 14796.2 | ±51.6 |
| cloudflare-rtmps-main-b2-2 | 900 / 900 | unmeasured / 0 | 30.0 | 9045.8 / 13738.9 / 14855.2 | ±53.9 |
| cloudflare-srt-main-b0-1 | 899 / 839 | unmeasured / 0 | 29.9 | 8327.7 / 11334.0 / 12659.2 | ±56.5 |
| cloudflare-srt-main-b2-1 | 899 / 899 | unmeasured / 0 | 30.0 | 9023.2 / 13439.2 / 14843.3 | ±44.6 |
| cloudflare-srt-main-b2-2 | 899 / 899 | unmeasured / 0 | 30.0 | 9106.2 / 12557.2 / 13370.9 | ±52.5 |
| local-rtmps-avc-b2-extra | 994 / 994 | 0 / 0 | 35.3 | 607.3 / 611.1 / 650.8 | ±60.5 |
| local-rtmps-hevc-b2-extra | 988 / 988 | 0 / 0 | 35.2 | 606.0 / 610.6 / 689.2 | ±47.0 |
| local-rtmps-hevc-b2-proxy-extra | 992 / 992 | 0 / 0 | 35.3 | 590.0 / 606.7 / 637.6 | ±52.7 |
| local-rtmps-main-b0-1 | 987 / 987 | 0 / 0 | 35.1 | 478.1 / 494.4 / 508.4 | ±50.0 |
| local-rtmps-main-b2-1-input15 | 493 / 493 | 0 / 0 | 35.1 | 735.4 / 741.2 / 755.3 | ±52.8 |
| local-rtmps-main-b2-1-input60 | 2048 / 2048 | 0 / 0 | 35.3 | 536.4 / 546.2 / 618.8 | ±53.0 |
| local-rtmps-main-b2-1 | 993 / 993 | 0 / 0 | 35.2 | 658.5 / 664.2 / 674.0 | ±57.4 |
| local-rtmps-main-b2-2 | 997 / 997 | 0 / 0 | 35.5 | 620.8 / 634.9 / 642.2 | ±52.5 |
| local-srt-hevc-b2-extra | 988 / 988 | 0 / 0 | 35.1 | 896.0 / 913.4 / 949.5 | ±50.0 |
| local-srt-main-b0-1 | 994 / 994 | 0 / 0 | 35.4 | 788.1 / 792.4 / 809.6 | ±50.6 |
| local-srt-main-b2-1 | 994 / 994 | 0 / 0 | 35.4 | 911.4 / 916.8 / 929.7 | ±50.1 |
| local-srt-main-b2-2 | 989 / 989 | 0 / 0 | 35.2 | 932.0 / 935.6 / 958.8 | ±52.6 |
