# LearnForge v1.0.0

First public release of **LearnForge**, the university assessment and learning platform with a native Windows desktop application powered by Tauri 2.

## Highlights

- **Native Windows Desktop Application (`x64`):** Installable Windows desktop client connecting securely over HTTPS to the hosted LearnForge backend (`https://learnforge-backend-7ty6.onrender.com`), with no local database or backend setup required.
- **Role-Based Portals:**
  - **Admin:** Master courses, course versioning, offering management, manual & bulk Excel student/faculty account provisioning, and email delivery monitoring.
  - **Faculty:** Redesigned Faculty Portal with course offerings, student & group management, assessment creation (quizzes & Java coding labs), draft/AI review studio, and reports.
  - **Student:** Redesigned Student Portal with chapter-based learning workspace, timed quizzes, Java coding assessments, results, and account settings.
- **Startup & Network Reliability:**
  - Bounded `20s` HTTP request timeouts (`AbortController`) with proper timer and signal cleanup.
  - Cold-start awareness (`"Waking up LearnForge server..."` indicator after 4 seconds) and a recovery screen with **Retry** and **Continue to Sign In** actions when the backend is temporarily unreachable.
  - Session preservation on transient network/timeout errors during background session checks, while preserving explicit HTTP `401`/`403` sign-out behavior and cross-origin CSRF protection (`SameSite=None; Secure`).

## Windows Installer Artifact

| Property | Value |
| --- | --- |
| File | `LearnForge_1.0.0_x64-setup.exe` |
| Platform | Windows 10 / Windows 11 (`x64`, NSIS installer) |
| Size | `2,790,821` bytes (`2.66 MiB`) |
| SHA-256 | `2e4caa1477f058d4daf54d31bf7af90e47f8f82e4249fa4e9dce7ae31b71979f` |

Verify the checksum in PowerShell before installing:

```powershell
Get-FileHash .\LearnForge_1.0.0_x64-setup.exe -Algorithm SHA256
```

> **Windows SmartScreen Notice:** Because this `v1.0.0` installer is not signed with an EV/commercial code-signing certificate, Windows SmartScreen may display *"Windows protected your PC"*. Click **More info** → **Run anyway** after verifying the SHA-256 checksum above.

## License

Released under the [MIT License](../LICENSE) (`Copyright (c) 2026 LearnForge contributors`).
