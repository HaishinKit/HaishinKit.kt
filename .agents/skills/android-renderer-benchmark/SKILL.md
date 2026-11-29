---
name: android-renderer-benchmark
description: HaishinKit.ktの実機でOpenGLとVulkanのMediaCodecスループットや30fpsカメラ入力・出力間隔を比較し、数値データとグラフをAPIドキュメントに記録する。
---

# Android renderer benchmark

HaishinKit.ktの既存の計測器を使う。コマンドはリポジトリルートから実行する。
条件・計測点の定義は `vulkan/module-docs.md` の
「MediaCodec throughput benchmark」「30 fps camera frame intervals」を先に読む。
このスキルの利用だけでPR作成・push・mergeや端末設定変更の追加許可を得たとは扱わない。

## 対象と準備

- 指定された端末と実験を選ぶ。実カメラの間隔比較と、カメラなしの合成映像の
  スループットは別の実験。カメラ比較だけの依頼で合成実験を追加しない。
- 変更は作業専用worktreeで行う。既存の同じ作業用worktreeがあれば継続する。
- `adb devices -l` で対象を特定し、`ANDROID_SERIAL` を設定する。
  複数端末の既定選択や以前のセッションのシリアル番号に依存しない。
- ARM64、API 29以上、Vulkan対応、ロック解除済み、60 Hzが前提。
  PINを回避せず、必要ならユーザーに解除を依頼する。カメラ実験は背面カメラの
  PRIVATE 1920×1080とAE `[30,30]` が必要。非対応やテストのskipを成功と記録しない。
- OS fingerprint、ソースSHA、電源・背景負荷の条件を記録する。
  ユーザーの別アプリを停止したり、画面・電源設定を黙って変更しない。
  設定を変更した場合は元の値を保存して終了時に戻す。

```shell
adb devices -l
# 確認した対象を指定する。複数端末でも以降のadbはこの端末だけを操作する。
export ANDROID_SERIAL=実機のシリアル番号
adb shell getprop ro.build.fingerprint
git submodule update --init --recursive
./gradlew :vulkan:assembleReleaseAndroidTest \
  --init-script vulkan/benchmarks/release.init.gradle \
  -Pandroid.injected.build.abi=arm64-v8a --max-workers=2
adb install -r -t vulkan/build/intermediates/apk/androidTest/release/vulkan-release-androidTest.apk
```

Android SDKとJDKはその環境のものを使い、必要なら `ANDROID_HOME` と `JAVA_HOME`
を指定する。Releaseのcore/Vulkanと最適化されたネイティブコードを使うため、上記の
init scriptを省略しない。アプリ全体にR8を適用した製品ビルドとは区別する。
ビルド中に計測対象のソースを編集しない。実際にAPKをビルドしたSHAを記録する。

## 実カメラの間隔比較

計測器は `CameraCodecIntervalBenchmarkTest#compareCameraIntervals`。
固定1080p/30、H.264 16 Mbps要求、同一端末では同じhardware encoderを使う。
短い動作確認は1回・5秒・warmup 2秒。本計測は各方式4回・30秒・warmup 5秒。
順序の交互化と3秒の休止は計測器に任せる。短い試行を本計測の集計に混ぜない。
条件を変える必要があれば変更を明記し、既存結果と同条件とは記載しない。

```shell
adb shell pm grant com.haishinkit.vulkan.test android.permission.CAMERA
```

計測出力はリポジトリ外の専用ディレクトリに保存する。次の例はsubshell内で実行し、
失敗や中断でも自分が開始したapp-only traceを停止する。

```shell
(
  set -eu
  run_dir=$(mktemp -d "${TMPDIR:-/tmp}/haishinkit-camera.XXXXXX")
  printf 'Recording directory: %s\n' "$run_dir"
  trace_started=false
  stop_trace() {
    if [ "$trace_started" = true ]; then
      adb shell atrace --async_stop > "$run_dir/camera.atrace"
      trace_started=false
    fi
  }
  trap stop_trace EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  adb shell atrace --async_start -b 8192 -a com.haishinkit.vulkan.test
  trace_started=true
  adb shell am instrument -w -r \
    -e class com.haishinkit.vulkan.CameraCodecIntervalBenchmarkTest#compareCameraIntervals \
    -e cameraIntervalBenchmark true -e cameraBenchmarkRepetitions 4 \
    -e cameraBenchmarkSeconds 30 -e cameraBenchmarkWarmupSeconds 5 \
    -e benchmarkRevision "$(git rev-parse HEAD)" \
    com.haishinkit.vulkan.test/androidx.test.runner.AndroidJUnitRunner > "$run_dir/camera.log" 2>&1
  stop_trace
  ruby vulkan/benchmarks/camera_interval_stats.rb \
    "$run_dir/camera.log" "$run_dir/camera.atrace" "$run_dir/camera.json.gz"
  ruby vulkan/benchmarks/camera_interval_summary.rb "$run_dir/camera.json.gz"
)
```

他の計測のtraceが実行中なら停止・上書きせず調整する。`am instrument` はテスト失敗でも
終了コード0になり得る。集計器が要求する `OK (1 test)`、完了マーカー、全8試行、
Release、60 Hz、適用AE範囲、Surface成功、trace非wrapを必ず確認する。
traceがwrapした試行は、大きいバッファで実験全体をやり直す。

Release APKは `run-as` を使えない。ログを失った場合は
`CameraCodecIntervalBenchmarkTest#exportLastResult` を
`-e cameraIntervalExport true` で呼び出してアプリ内の保存済み記録を再出力できる。
sourceRevision・completeと対応するtraceを確認し、古い記録を混ぜない。

## 合成映像のスループット

明示的に対象とされた場合に行う。計測器は
`RendererCodecBenchmarkTest#comparePacedEncoderThroughput`、有効化は
`-e rendererBenchmark true`。カメラ実験とは異なりtraceを有効にしない。
既存ドキュメントのRelease実行例と標準の3回×10秒、warmup 3秒を使う。
4条件は720p/60、1080p/30、1080p/60、2160p/60。
全trialの成功と、計測後の復号画像の寸法・非一様輝度チェックを確認する。
ログの `benchmark_document=` のJSONを保存し、`vulkan/benchmarks/summarize.rb` で集計する。
復旧は `RendererCodecBenchmarkTest#exportLastResult` と `-e rendererBenchmarkExport true`。

## 記録・グラフ・検証

- カメラの数値記録は `vulkan/benchmarks/YYYY-MM-DD-device-camera-intervals.json.gz`。
  `camera`・`output`・`input` 配列を除いた同じ内容に `rawFile` とファイル名を加え、
  `.summary.json` として保存する。撮影画像や映像は保存・公開しない。
- `camera_interval_summary.rb` の表を使い、fps、各試行のp99の中央値と範囲、
  全試行の最長間隔、33.333±5 msの割合を確認する。露光、温度、thermal、
  camera frame-number gaps、PTS対応率と非増加PTSも確認する。
  露光・sensor frame durationが未提供の場合は `-1`（旧記録は `0`）。対応する統計の
  `count` と `missingCount` を確認し、未提供値を実測0 msとして扱わない。
- グラフは `vulkan/benchmarks/plot_camera_intervals.py`。
  作業用venvに `matplotlib==3.9.4` を用意して実行する。カメラの全archiveを自動検出し、
  分布図とp99比較図を生成する。合成映像の図は現在のPixel 8記録を使うため、
  別の合成結果を追加する場合は対象ファイル・ラベルも更新する。
  分布図は全試行の間隔をpoolし、p99図は試行ごとのp99の中央値・最小・最大。
  軸と対象端末、点と範囲の意味を保持し、生成画像を目視する。
- `ruby vulkan/benchmarks/test_camera_interval_stats.rb` と
  `ruby vulkan/benchmarks/verify_camera_intervals.rb 保存先.json.gz` を実行する。
  後者はraw samplesから各試行の統計を再計算し、`.summary.json` との一致も確認する。
- `vulkan/module-docs.md` に条件、端末/OS/codec、測定日、実測ソースSHA、
  表・グラフ・rawデータへのリンクを追加する。既存データを上書きしない。
  公開画像とrawリンクは保存済みコミットSHAを固定する。
  `./gradlew :dokkaGenerate --init-script .github/gradle/dokka.init.gradle` で
  生成したVulkan referenceの表・画像リンクを確認する。生成物 `docs/` はコミットしない。

Surfaceのstart/returnはproducer側API境界で、encoderハードウェアの消費時刻ではない。
output arrivalはdrain threadが受け取った時刻、PTSはmedia timeline。
sensor・PTS・BOOT clock間を減算して絶対遅延を算出しない。
PTS対応だけでcamera画像の重複・drop数を推定しない。
30 fps平均やPTSの規則性だけで配送の安定性を結論づけない。
端末/OS・自動露光・非校正の撮影条件の違いを踏まえ、backendの一般的な優劣や
GPU・driver・MediaCodec単体の原因を断定しない。

データ回収後に自分のtraceを停止し、今回インストールしたtest APKだけを片付ける。
既存test APKがあった場合は勝手に削除せず、保存/復旧方法を確認する。
成果の保存を確認してから専用worktreeを整理する。計測失敗なら得られた条件と
失敗箇所を報告し、成功値を補完しない。
