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
- Update the Dokka interoperability results with the release version, measured code revision, environment, protocol/codec settings, results, evidence, and limitations before tagging. Missing credentials, unsupported test conditions, skipped tests, and failures are not successful verification; resolve them or obtain an explicit release exception.
- Rerun affected cases after executable code changes. Documentation-only result commits must identify the original measured revision and do not require repeating identical measurements. Keep credentials out of source, logs, and published results.
