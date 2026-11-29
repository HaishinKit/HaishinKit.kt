# Kotlin member ordering

- Apply these ordering rules consistently across Kotlin classes and objects.
- Group properties before methods, with public properties before private properties.
- Place `init` blocks at the beginning of the method section, followed by public methods, then private methods.
- Preserve initialization dependencies when arranging properties and `init` blocks.

# GitHub Actions conventions

- Use Ruby and its standard library for helper scripts in GitHub Actions and Fastlane. Do not introduce Python for workflow helpers.
- Use shell for simple command execution. Prefer existing Fastlane lanes for shared build and release logic.
- Failure-reporting helpers must work even when dependency installation or `ruby/setup-ruby` fails: use runner-provided Ruby without Bundler or additional gems.
- If Ruby cannot reasonably satisfy a requirement, explain the constraint before introducing another scripting language.

# Local streaming interoperability checks

- Use MediaMTX as the sole real server for localhost RTMP, SRT, and RTC (WHIP/WHEP) interoperability checks. Add other servers or hosted services only when explicitly requested.
- Verify media delivery and receiver-side audio/video decoding, rather than connection success alone. Record the MediaMTX version, endpoint, codecs, and checks actually performed.
- Keep focused unit and socket regression tests with test peers for lifecycle and error cases. These complement MediaMTX interoperability checks; do not report them as MediaMTX verification.

# Streaming interoperability before minor releases

- Before releasing a new minor version, use the shared `haishinkit-stream-interop` skill to verify the releasing Kotlin implementation against localhost MediaMTX and the configured Cloudflare Stream RTMPS, SRT, and WHIP endpoints.
- Use the Swift-generated test signal as the common source across Swift/Kotlin checks. Verify publishing and receiving, decoded video and non-silent audio, startup time, receiver latency, freezes, and A/V synchronization where measurable. Record the measurement boundary and clock uncertainty; report unavailable metrics explicitly.
- Update the English Dokka report at `reports/streaming-compatibility.md` and its Japanese companion at `reports/streaming-compatibility.ja.md` with the release version, measured code revision, environment, protocol/codec settings, results, evidence, and limitations before tagging. Keep MediaMTX and Cloudflare Stream in separate sections. Include the reports documentation project in the root Dokka publication; it is documentation-only. Missing credentials, unsupported test conditions, skipped tests, and failures are not successful verification; resolve them or obtain an explicit release exception.
- Keep these source paths and the generated latest-report URL stable and update them for each minor release; lead each edition with the exact release version, tag, and test date, and keep the measured commit hash as supplemental reproducibility information. Do not label development-run evidence as release verification. Git history preserves earlier editions. Write concise reports: keep results, conditions, retries, and untested items; put detailed reproducibility data in a supplement and maintenance instructions here. English is primary, Japanese is the maintainer's companion translation, and each repository reports its own SDK results for sponsors and adopters. Retain the actual measurement date and revision when carrying evidence forward; do not present old observations as a new test. Patch releases still require affected-case checks rather than an automatic full matrix.
- Rerun affected cases after executable code changes. Documentation-only result commits must identify the original measured revision and do not require repeating identical measurements. Keep credentials out of source, logs, and published results.
