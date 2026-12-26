# Contributing

Use GitHub Issues for feature requests and ordinary defects. Include the platform, OS version, ThaiBridge version, expected behavior, and a short reproduction. Use synthetic speech or neutral sample text. Share any security-sensitive reproduction through the private reporting route in [SECURITY.md](SECURITY.md).

For a patch, open a small pull request with the behavior change and the checks you ran. Keep builds on the [pinned prerequisites](docs/guides/BUILD-0.3.md). Use the focused recovery test for macOS storage changes. For Android behavior changes, describe a manual check that uses disposable data.

Keep credentials, signing material, model weights, local build outputs, recordings and transcripts outside Git. Identify any third-party material and its license in the pull request.

Contributions to project-owned source are licensed under Apache 2.0. Submit work you have authority to contribute. [Project license](LICENSE)
