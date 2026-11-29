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
