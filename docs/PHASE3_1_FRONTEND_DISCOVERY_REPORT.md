# Phase 3.1 — Frontend Discovery & Architecture Report

**Project:** `D:\CollegePlatform\learnforge-platform`  
**Phase:** Phase 3 — Frontend Design and Implementation (**Stage 3.1: Discovery Only**)  
**Baseline:** Stage 5.5 Approved (`main` @ `e6cc42b`, tag `phase-1-complete` @ `9bed39c`)  
**Status:** Awaiting Review & Approval (Zero source files created or edited)

---

## 1. Existing Frontend Assessment

### 1.1 Current Stack & Tooling (`frontend/package.json`)
| Layer | Current Package & Version | Notes |
| :--- | :--- | :--- |
| Framework | `react` `^18.3.1`, `react-dom` `^18.3.1`, `typescript` `~5.6.3` | Strict TS project references (`tsconfig.app.json`, `tsconfig.node.json`) |
| Bundler | `vite` `^5.4.11`, `@vitejs/plugin-react` `^4.3.4` | Proxy configured for `/api` & `/actuator` -> `http://127.0.0.1:8081` |
| Styling | `tailwindcss` `^3.4.17`, `postcss` `^10.4.49`, `autoprefixer` `^10.4.20` | Utility-first CSS; extends `navy` (`950`, `900`, `800`) only |
| Routing & Data | `react-router-dom` `^7.1.1`, `@tanstack/react-query` `^5.62.7` | `retry: false`, `refetchOnWindowFocus: false` global defaults |
| Icons | `lucide-react` `^0.468.0` | Clean SVG icon set already bundled |
| Testing | `vitest` `^2.1.8` (`v2.1.9` installed), `@testing-library/react` `^16.1.0`, `jsdom` `^25.0.1` | 3 suites / **11/11 tests pass** (`npm.cmd test` on Node `v24.20.0`) |

### 1.2 Reusable Assets (Keep & Build Upon)
- **CSRF-Hardened HTTP Client (`frontend/src/api/client.ts`):** `apiRequest<T>` with `credentials: 'include'`, `XSRF-TOKEN` cookie reading, `ensureCsrfToken()`, single automatic `403` CSRF-refresh retry, and normalized `ApiClientError` (`status`, `errorCode`, `fieldErrors`).
- **Session & RBAC Infrastructure (`src/context/AuthContext.tsx`, `src/components/ProtectedRoute.tsx`):** Server-verified `/api/v1/auth/me` bootstrap, `mustChangePassword` enforcement gate, role-scoped `ProtectedRoute`, and `getHomePathForRole`.
- **Phase 1 Auth & Admin Services (`src/services/authService.ts`, `adminService.ts`, `workspaceService.ts`, `src/types/api.ts`):** Strongly typed wrappers for login, activation, password rotation, admin metrics, user lifecycle, lock governance, and immutable audit trail.
- **Accessibility Foundation (`src/index.css`, `src/components/ConfirmDialog.tsx`):** Native `<dialog>.showModal()` with `overscroll-behavior: contain`, `font-size: max(1rem, 1em)` input anti-zoom rule, `:focus-visible`, `:user-invalid`, `.visually-hidden` skip links, and `.table-region` container-query wrapper.
- **Working Phase 1 Pages (`11` pages):** `LoginPage`, `ActivateAccountPage`, `ChangePasswordPage`, `AdminDashboardPage`, `UserManagementPage`, `CreateUserPage`, `UserDetailsPage`, `AccountLockManagementPage`, `AuditLogsPage`, `UnauthorizedPage`, `NotFoundPage`.

### 1.3 Gaps & Structural Refactoring Needed
1. **Shell & Visual Refinement:** `AppLayout.tsx` currently places all links in a dark `bg-navy-950` top bar with `bg-slate-50` body background and lacks a scalable role workspace shell (collapsible responsive sidebar + top utility bar + breadcrumbs) needed for multi-level Course -> Chapter -> Quiz / Coding navigation. Colors should shift from cool gray (`bg-slate-50`) to the requested **warm off-white canvas** with clean crisp white cards, restrained cobalt accents, and stronger table/typographic hierarchy.
2. **Placeholder Role Workspaces:** `FacultyLandingPage.tsx` and `StudentLandingPage.tsx` currently call only `/api/v1/faculty/overview` and `/api/v1/student/overview` (`PHASE_1_FOUNDATION`).
3. **Missing Phase 3 Product Workflows (No UI yet):**
   - Admin operational visibility into Phase 2 execution jobs (`execution_jobs`) and course/platform governance.
   - Faculty course authoring, chapter sequence editor, study content editor, MCQ assessment builder, Java 21 coding problem authoring (with separate **public** sample tests vs **hidden** weighted grading tests), student enrollment management, and full diagnostic grading/submission inspector.
   - Student course library, chapter progression sidebar with **dual completion gates** (both MCQ quiz passed **and** Java coding test passed to unlock the next chapter), interactive MCQ runner, self-hosted **CodeMirror 6** Java 21 workspace (`Main.java`), live execution status polling (`QUEUED -> COMPILING -> RUNNING -> Terminal`), attempt history, and redacted results view (never exposing hidden test inputs/expected/actual outputs).
4. **Strict Backend CSP Constraint (`SecurityConfig.java:44-54`):**
   Backend serves `Content-Security-Policy`:
   `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'`.
   - Zero Google Fonts CDNs, zero external JS/CSS CDNs, and **zero runtime `'unsafe-inline'` `<style>` injections** are permitted. All fonts (`@fontsource`) and **CodeMirror 6** styles must bundle cleanly within Vite under `'self'`. (Special verification required for CodeMirror's `style-mod`: verify whether `adoptedStyleSheets` or CSS extraction avoids CSP `style-src 'self'` violations cleanly in Chromium/Firefox; configure bundled static CSS if needed.)
5. **Backend API Readiness Dependency:** Stage 5.6 (Course, Chapter, MCQ, Coding REST APIs on `backend`) has **not started yet**. Phase 3 implementation must sequence Design System + Phase 1/Shell upgrades immediately in Stage 3.2, followed by Student/Faculty/Admin Phase 2 UI modules bound to exact API contracts (and never displaying fabricated metrics or stubbed data).

---

## 2. Available Tools & Skills Assessment (Verified Read-Only)

| Tool / Skill | Empirical Check Performed | Actual Capability & Constraint | Recommendation |
| :--- | :--- | :--- | :--- |
| **`modern-web-guidance` skill + CLI** | Ran `npx.cmd -y modern-web-guidance@latest search` across dialog, table, and light-theme contrast queries (`C:\Program Files\nodejs` on `PATH`) | Fully functional. Returns focused, Baseline-aware HTML/CSS/ARIA guides (native `<dialog>`, responsive tables, `tabular-nums`, `:user-invalid`, contrast, container queries). *(Note: `npx.cmd` / `npm.cmd` required in PowerShell rather than `npm.ps1` due to execution policy.)* | **Use in every Phase 3 UI stage** before building tables, drawers, tabs, forms, selects, and color/typography rules. |
| **`shadcn` MCP (`@shadcn` registry)** | Called `get_project_registries`, `list_items_in_registries` (`@shadcn`), and `view_items_in_registries` (`button`, `table`) | Registry live with **471 items**. `components.json` is not initialized in `frontend/` yet. Items target Tailwind + Radix primitives (`@radix-ui/*` + `cn` utility via `clsx`/`tailwind-merge`). | **Use selectively as architectural reference / primitive templates**, adapting cleanly to Tailwind `3.4.17` and our custom warm off-white + deep-navy tokens while keeping lightweight native `<dialog>` where already implemented. |
| **`motionsites` MCP** | Called `my_account` and `find_designs(part: 1)` | Account is on **`free` plan** (`paid: false`, `design_md: false`, `templates: false`, `premium_app_prompts: false`, `3` free prompts max). Catalog (`752` items) focuses on 3D hero sections, animated landing pages, dark portfolios, and video backgrounds. | **Do not use.** Misaligned with light-mode academic SaaS workspace aesthetic, restricted on free tier, and conflicts with "no unnecessary animations / no dark main backgrounds / no decorative clutter". |
| **`playwright` MCP / `context7` MCP** | Configured in workspace (`mcp/playwright`, `mcp/context7`) | Available for verifying `@codemirror/*` / `@tanstack/react-query` APIs (`context7`) and running live browser DOM/CSP/accessibility checks (`playwright`) during verification stages. | **Use `context7`** during Stage 3.5 CodeMirror 6 integration and **`playwright`** for final E2E/CSP verification. |

---

## 3. Proposed Frontend Architecture & Component Strategy

### 3.1 Architectural Principles
- **Feature-Oriented Modular Layout** inside `frontend/src/`:
  - `src/app/` — Router config (`AppRoutes`), query client setup, role guards (`ProtectedRoute`), error boundary.
  - `src/components/ui/` — Design-system primitives (`Button`, `Card`, `Badge`, `DataTable`, `Tabs`, `Select`, `Breadcrumbs`, `Drawer`, `ModalDialog`, `EmptyState`, `SkeletonBlock`, `PageHeader`, `MetricCard`, `CodeViewer`).
  - `src/components/assessment/` — Shared domain widgets (`ChapterGateIndicator`, `QuestionOptionList`, `SubmissionStatusBadge`, `TestCaseOutcomeList`, `PublicSampleDiff`, `AttemptHistoryTable`, `JavaCodeEditor` wrapping CodeMirror 6).
  - `src/features/auth/` — Login, Activation, Mandatory Password Change (preserving all existing flows/tests).
  - `src/features/admin/` — Dashboard, Users, User Detail, Locks, Audit Logs, Execution Queue/Worker Monitor.
  - `src/features/faculty/` — Courses, Course Builder (Chapters + Study Notes + MCQ Editor + Coding Problem & Public/Hidden Test Case Editor), Enrollments, Cohort Analytics & Submission Inspector.
  - `src/features/student/` — Dashboard, Course Catalog/Enrolled Courses, Course Workspace (Chapter Rail + Dual Unlock Gate + Study Content + Quiz Runner + Coding IDE + Attempts & Feedback).
  - `src/services/` & `src/types/` — Domain-split typed clients (`authService`, `adminService`, `facultyService`, `studentService`) sharing the untouched `apiRequest` CSRF/session foundation.
- **State Management Strategy:**
  - **Server State (`@tanstack/react-query`):** Query keys organized hierarchically (`['student','courses']`, `['student','chapter', chapterId]`, `['student','submission', submissionId]`). Polling for active coding submissions uses `refetchInterval` driven by submission status (`400 ms -> 1000 ms` while `QUEUED | COMPILING | RUNNING`, immediately returning `false` on terminal states: `PASSED | FAILED | COMPILATION_ERROR | TIME_LIMIT_EXCEEDED | MEMORY_LIMIT_EXCEEDED | RUNTIME_ERROR | CANCELLED | SYSTEM_ERROR`).
  - **Local Ephemeral UI State:** React state + `useReducer` for unsaved quiz answers / active editor draft (with `localStorage` draft backup keyed by `(userId, problemId)` cleared on explicit reset/submit, never caching hidden inputs or credentials) + URL search params for table filters/pagination/tabs.
  - **Strict CSP Compliance:** Zero inline event handlers, zero runtime CDN requests, zero `eval`/`new Function`, self-hosted fonts + bundled CSS.

### 3.2 Component Strategy & Accessibility Rules
- **Tables (`DataTable<T>`):** Full semantic `<table>`, `<thead>`, `<tbody>`, `<th scope="col">`, `tabular-nums` alignment on numeric columns, `.table-region` horizontal overflow container, keyboard-accessible row/action triggers, explicit empty/error states, and server-side pagination reuse (`PaginationControls`).
- **Modals & Drawers:** Native `<dialog>.showModal()` with `aria-labelledby`, `aria-describedby`, `Esc` dismissal, zero scroll chaining, and focus restoration.
- **Java Code Editor (`JavaCodeEditor`):** Lazy-loaded chunk (`React.lazy` + `Suspense`) wrapping CodeMirror 6 (`Main.java` fixed header badge, read-only package warning, line numbers, bracket matching, Java syntax highlighting, copy/reset-to-starter controls with confirmation dialog, byte counter enforced against `65,536` UTF-8 bytes, keyboard shortcut hint, and `aria-label`). **Always light editor surface** (`#FFFFFF` / `#FBFBFA`) matching the light-mode workspace aesthetic.
- **Dual-Gate Chapter Unlock UX:** Explicit two-part gate checklist rendered in both the Course Chapter Rail and Chapter Overview:
  1. `MCQ Quiz` status pill (`Not Attempted | Attempted | Passed ≥ threshold%`)
  2. `Java Coding Assessment` status pill (`Not Submitted | Evaluating | Passed ≥ passing_score_percent%`)
  - Next chapter displays explicit unlock criteria cleanly (*"Pass both the Chapter Quiz and Coding Problem to unlock Chapter 2"*) rather than vague disabled icons.

---

## 4. Role-Wise Information Architecture & Navigation

### 4.1 Role Navigation Architecture
Unified light-mode shell (`AppShell`):
- **Left Navigation Rail (`248px` on `lg+`, slide-over `<dialog>` drawer on `< lg`):** Clean role branding + grouped navigation links (`4px` active navy indicator + light slate/tint active state — never heavy dark chrome).
- **Top Utility Bar (`56px` white sticky border-b):** Breadcrumb trail, quick role badge, current user menu, Security (`/change-password`), Sign out.

#### Role 1: Admin (`ROLE_ADMIN`)
| Route | Label | Primary Purpose | Data Source |
| :--- | :--- | :--- | :--- |
| `/admin` | Overview | Directory & lock totals, platform operational summary, recent audit feed | Live Phase 1 (`GET /api/v1/admin/dashboard`) |
| `/admin/users` | Users | Filterable user table (`ADMIN`, `FACULTY`, `STUDENT`), status badges, quick links | Live Phase 1 (`GET /api/v1/admin/users`) |
| `/admin/users/new` | Provision User | Create invited user & display one-time activation link cleanly | Live Phase 1 (`POST /api/v1/admin/users`) |
| `/admin/users/:id` | User Profile | Role/status management, token reissue, lock/unlock actions, full lock history | Live Phase 1 (`GET /api/v1/admin/users/{id}`) |
| `/admin/locks` | Account Locks | Active lock queue & historical resolution audit modal | Live Phase 1 (`GET /api/v1/admin/locks`) |
| `/admin/audit-logs` | Audit Trail | Filterable security & execution audit logs (including `CODING_*` Phase 2 actions) | Live Phase 1 (`GET /api/v1/admin/audit-logs`) |
| `/admin/execution-jobs` | Execution Queue | Monitor `PENDING` / `LEASED` / `DEAD_LETTER` jobs, `SYSTEM_ERROR` alerts, queue lag | Stage 5.6 (`GET /api/v1/admin/execution-jobs`) |
| `/change-password` | Security | Rotate own password cleanly | Live Phase 1 |

#### Role 2: Faculty (`ROLE_FACULTY`)
| Route | Label | Primary Purpose | Data Source |
| :--- | :--- | :--- | :--- |
| `/faculty` | Dashboard | Authored courses summary, active grading queues, recent submission activity | Phase 1 `/overview` + Stage 5.6 Faculty APIs |
| `/faculty/courses` | Courses | Searchable course catalog owned by faculty, create/publish/archive controls | Stage 5.6 |
| `/faculty/courses/:courseId` | Course Studio | Split layout: ordered chapter manager, enrollment roster, course completion overview | Stage 5.6 |
| `/faculty/courses/:courseId/chapters/:chapterId` | Chapter Authoring | Structured tabs: Study Guide Markdown, MCQ Bank & Passing Threshold, Coding Problem (`Main.java`, starter code, `500–2000 ms` limit, `1–100%` passing score, public vs hidden weighted test cases) | Stage 5.6 |
| `/faculty/coding-tests/:testId/submissions` | Submission Review | Cohort score table, inspect student `Main.java` source, weighted score breakdown, and full per-case public **and** hidden diagnostic excerpts | Stage 5.6 |
| `/change-password` | Security | Rotate own password | Live Phase 1 |

#### Role 3: Student (`ROLE_STUDENT`)
| Route | Label | Primary Purpose | Data Source |
| :--- | :--- | :--- | :--- |
| `/student` | Learning Hub | Enrolled courses with exact chapter completion ratios (`X of Y unlocked`), pending assessments | Phase 1 `/overview` + Stage 5.6 Student APIs |
| `/student/courses` | My Courses | Enrolled courses & optional catalog enrollment view | Stage 5.6 |
| `/student/courses/:courseId` | Course Workspace | Chapter rail showing `Completed`, `Unlocked`, and `Locked` chapters + dual-gate progress banner | Stage 5.6 |
| `/student/courses/:courseId/chapters/:chapterId` | Chapter Overview | Structured reading/study section + side-by-side status cards for Chapter Quiz & Coding Assessment | Stage 5.6 |
| `/student/courses/:courseId/chapters/:chapterId/quiz` | MCQ Assessment | Accessible single/paged MCQ assessment, answer persistence guard, confirmation dialog, immediate graded review | Stage 5.6 |
| `/student/courses/:courseId/chapters/:chapterId/coding` | Java Coding Studio | Split workspace: left problem prompt + limits + public sample cases + submission history; right **CodeMirror 6** `Main.java` editor + Submit/Cancel controls + live evaluation status & public/hidden result panel *(strictly omitting hidden inputs/outputs)* | Stage 5.6 |
| `/student/progress` | Results & History | Unified attempt history table across all quizzes and coding submissions, filterable by course and outcome | Stage 5.6 |
| `/change-password` | Security | Rotate own password | Live Phase 1 |

---

## 5. Design System Specification

### 5.1 Color Palette (Light Mode Only — Academic Enterprise SaaS)
| Token Role | Hex | Tailwind Mapping / CSS Var | Usage & Contrast Verification |
| :--- | :--- | :--- | :--- |
| **App Background (Warm Off-White)** | `#F8F7F4` | `--bg-canvas` / `bg-canvas` | Main page backdrop across auth & app shells |
| **Subtle Surface Tint** | `#F2F0EB` | `--bg-subtle` | Table zebra hover, inactive chip surface, code gutter |
| **Primary Card / Panel Surface** | `#FFFFFF` | `--bg-surface` / `bg-white` | Cards, data tables, sidebar, top utility bar, editor pane |
| **Hairline Border / Divider** | `#E5E2DC` | `--border-subtle` | 1px crisp structural card/table dividers (replaces heavy shadows) |
| **Strong Input / Control Border** | `#CFCAC0` | `--border-strong` | Form inputs, secondary button outlines |
| **Primary Ink (Text)** | `#131C2E` | `--text-primary` | Headings & primary body copy (`> 14:1` contrast on white) |
| **Secondary Ink** | `#475569` | `--text-secondary` | Helper text, subtitles, table labels (`> 6.8:1` on white) |
| **Muted Ink** | `#64748B` | `--text-muted` | Timestamps, metadata captions (`> 4.6:1` on white) |
| **Primary Brand (Deep Navy)** | `#0F2347` | `--brand-navy` (`#173262` hover) | Primary CTA buttons, active rail accent, brand mark |
| **Restrained Accent (Cobalt Blue)** | `#1D4ED8` | `--accent-blue` (`#EFF6FF` tint) | Active links, focus rings (`3px`), inline active progress bar |
| **Semantic Success** | `#15803D` / `#ECFDF5` | `--status-success` | `PASSED`, `ACTIVE`, `Unlocked`, `UNLOCKED` |
| **Semantic Warning** | `#B45309` / `#FFFBEB` | `--status-warning` | `INVITED`, `QUEUED`, `COMPILING`, `RUNNING`, pending gates |
| **Semantic Danger** | `#B91C1C` / `#FEF2F2` | `--status-danger` | `FAILED`, `COMPILATION_ERROR`, `LOCKED_INTEGRITY`, destructive confirm |

### 5.2 Typography
- **UI Font:** `@fontsource-variable/inter` (or `@fontsource/plus-jakarta-sans` + Inter fallback stack: `'Inter', system-ui, -apple-system, sans-serif`) — bundled locally for `font-src 'self'`.
- **Code / IDs / Scores Font:** `@fontsource/jetbrains-mono` (`'JetBrains Mono', ui-monospace, SFMono-Regular, monospace`) used in CodeMirror 6, `Main.java` diagnostics, `audit_logs` action IDs, and `tabular-nums` metric counters.
- **Scale & Hierarchy:**
  - Page Title (`h1`): `24px / 1.25`, weight `700`, `-0.02em` tracking
  - Section Heading (`h2`): `16px / 1.4`, weight `600`, `-0.01em` tracking
  - Card / Table Title (`h3`): `14px / 1.4`, weight `600`
  - Body / Form Input: `14px / 1.55` (`16px` minimum effective input size on small viewports via `max(1rem, 1em)`)
  - Table Cell / Dense Metadata: `13px / 1.45` with `font-variant-numeric: tabular-nums`
  - Eyebrow / Label: `11px / 1.3`, weight `600`, uppercase `0.06em` tracking

### 5.3 Spacing, Radii, Elevation & Breakpoints
- **Spacing Scale:** Strict `4px` base unit (`4, 8, 12, 16, 20, 24, 32, 48px`). Page gutter `24px` (`px-6`), card internal padding `20px–24px` (`p-5` / `p-6`), vertical section cadence `24px` (`space-y-6`).
- **Border Radii (Restrained, Not Bubbly):** `6px` (`rounded-md`) for inputs/badges/buttons, `8px` (`rounded-lg`) for standard cards/panels/tables, `10px` for auth container & modal `<dialog>`. Avoid pill-heavy or `rounded-3xl` cards.
- **Elevation:** Flat border-first architecture (`border border-[#E5E2DC]`) with minimal `0 1px 2px rgba(19, 28, 46, 0.04)` on primary cards and `0 12px 32px rgba(19, 28, 46, 0.14)` reserved strictly for modal `<dialog>` and drawers. Zero decorative gradients.
- **Responsive Breakpoints (Tailwind defaults + Container Queries):**
  - `< 640px` (`base`): Single column, drawer navigation, stacked IDE (prompt tabs above CodeMirror 6).
  - `640px` (`sm`): 2-column filter bars and stat rows.
  - `768px` (`md`): Compact tabular forms & horizontal action groups.
  - `1024px` (`lg`): Persistent `248px` left sidebar + fluid main workspace; split-pane Coding Studio (`42%` prompt / `58%` CodeMirror 6 IDE).
  - `1280px` (`xl`): Optimal `max-w-[1440px]` workspace width without excessive line lengths (`max-w-[70ch]` for markdown prompts).

---

## 6. Dependency Recommendations (Minimal & CSP-Safe)

| Candidate Package | Purpose | Add? | Justification |
| :--- | :--- | :--- | :--- |
| **`codemirror` + `@codemirror/view` + `@codemirror/state` + `@codemirror/lang-java` + `@codemirror/commands` + `@codemirror/language`** | Self-hosted Java 21 CodeMirror 6 IDE | **Yes (Stage 3.5)** | Required explicitly by approved `PHASE2_EXECUTION_ARCHITECTURE.md` (`Main.java` Java syntax highlighting, lightweight bundle vs Monaco, zero CDN). Must be verified with strict `style-src 'self'` CSP. |
| **`@fontsource/inter` & `@fontsource/jetbrains-mono`** | Self-hosted WOFF2 typography | **Yes (Stage 3.2)** | Satisfies `font-src 'self'` CSP with crisp enterprise UI & monospace coding fonts without external font requests. |
| **`@radix-ui/react-tabs`, `@radix-ui/react-dropdown-menu` (optional, headless)** | Complex ARIA widgets (`tablist`, menus) | **Conditional (Stage 3.3+)** | Only add specific tiny Radix primitives if needed for accessible keyboard navigation/roving tabindex where native HTML (`<dialog>`, `<details>`) doesn't cover tabs cleanly; avoid installing full UI mega-packs. |
| **`clsx` + `tailwind-merge`** | Deterministic class merging | **Optional (`<2 KB`)** | Helpful if extracting reusable design-system variants (`Button`, `Badge`, `Card`). |
| *Monaco Editor / Prism / Material UI / AntD / Framer Motion / Chart.js / Redux* | Heavy UI kits, animation engines, alternate stores | **No (Reject)** | React Query + React Context already handle state cleanly; Framer Motion violates restrained animation rule; heavy editors/kits add unnecessary bundle weight & CSP risk. |

---

## 7. Phased Implementation Roadmap (Small Reviewable Sub-Stages)

1. **Stage 3.2 & 3.2D — Approved Concept D Design System Foundation & Phase 1 UI:**
   - Adopt approved **Concept D — Editorial Learning Experience** (`#FDF8EC` warm cream canvas, `#EEE8D4` sand hero panels, `#FFBC1A` mustard, `#8966BD` lavender, `#2C2C2C` charcoal, `#232325` code surface, `olive`/`terracotta` semantic states), self-hosted `Outfit` + `Plus Jakarta Sans` + `JetBrains Mono` (`font-src 'self'`), custom geometric line artwork, updated `src/components/ui/` primitives, `AppLayout` (slim editorial sidebar + top gold arc + utility bar) & `AuthLayout`, and upgraded live Phase 1 pages (`Login`, `Activate`, `ChangePassword`, `AdminDashboard`, `Users`, `CreateUser`, `UserDetails`, `AccountLocks`, `AuditLogs`, honest `FacultyLanding`, honest `StudentLanding`).
2. **Stage 3.3 — Role Workspace Shells, Course Creation Foundation & Dual-Gate UX (API-Contract Ready):**
   - Implement Admin Execution Queue monitor view, Faculty Courses & Course Studio shell, and Student Learning Hub + Course Workspace + Chapter Progression Rail with explicit dual-gate unlock visual logic (`Quiz Passed + Coding Passed -> Unlocked`), backed by typed React Query hooks mapped to Stage 5.6 REST contracts (with clean empty/pending-backend states—zero fake data).
   - **Confirmed Faculty Three-Method Course Creation Requirement (Authoring Architecture):**
     1. **Manual Creation:** Interactive creation of courses, chapters, learning materials, and assessments.
     2. **Bulk Excel Import:** Downloadable `.xlsx` templates, schema/cell validation, staged preview, row-level error reporting, and import history audit log.
     3. **AI-Assisted Syllabus Authoring:** Syllabus text description or uploaded PDF ingestion generating proposed chapters, learning-material outlines, and question drafts.
     - *Mandatory Governance Rules:* All three creation methods must normalize into the **same underlying course data structure**; **AI-generated questions must be reviewed and edited or discarded by faculty before publication**; and **all imported or AI-generated content must remain unpublished (`DRAFT` / pending review) until explicitly approved by faculty**.
3. **Stage 3.4 — Faculty Three-Method Authoring Flows, AI Review Desk & Student MCQ Engine:**
   - Implement the complete three-method Faculty authoring workflows (Manual, Bulk Excel Import, AI Syllabus/PDF Drafts + Faculty Approval Queue), MCQ bank + weights/threshold authoring, Coding Problem authoring (public vs. hidden test case separation), and Student Interactive MCQ Runner with score/feedback breakdown.
4. **Stage 3.5 — Student Java 21 CodeMirror 6 IDE & Submission Feedback Workspace:**
   - Install & self-host CodeMirror 6 (`Main.java` Java highlighting, strict `64 KB` UTF-8 size validation, CSP `style-src 'self'` verification), implement split Coding Studio, live status polling (`QUEUED -> COMPILING -> RUNNING -> Terminal`), cancellation trigger, public sample result comparison, aggregate hidden test pass/fail summary (zero hidden data exposure), Student Results/History view, and Faculty Cohort Submission Inspector.
5. **Stage 3.6 — Accessibility, CSP, E2E & Integration Sign-off:**
   - Audit keyboard focus, screen-reader landmarks, light-mode contrast ratios, Vitest UI/RBAC/secret-isolation regression tests (verifying hidden test data never renders or queries for students), `tsc -b` + Vite production bundle audit, and Playwright browser verification against live Spring Boot + `execution-worker`.

---

## 8. Strictly Untouched Files & Boundaries

During Phase 3 implementation, the following **must remain completely untouched**:
- `D:\CollegePlatform\learnforge-platform\backend\src\main\resources\db\migration\V1__phase1_foundation.sql`
- `D:\CollegePlatform\learnforge-platform\backend\src\main\resources\db\migration\V2__phase2_m2_execution_schema.sql`
- All Phase 1 security, auth, session, and admin Java code under `backend/src/main/java/com/assessment/platform/`
- All `execution-worker/` source, tests, Dockerfile/seccomp config (`7561b2a9...`)
- Existing frontend auth/CSRF security contracts in `frontend/src/api/client.ts` & `frontend/src/context/AuthContext.tsx` (preserving all existing behavior and 11 passing Vitest assertions)
- Both existing external projects:
  - `D:\CollegePlatform\OnlineQuizManagementSystem`
  - `D:\CollegePlatform\modern-platform`
- Git history: zero commits, tags, or pushes without explicit authorization.
