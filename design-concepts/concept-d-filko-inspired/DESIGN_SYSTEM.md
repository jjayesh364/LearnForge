# Concept D — Filko-Inspired Editorial Design System (`concept-d-filko-inspired`)

## 1. Color Tokens (No Corporate Blue)

| Token Name | Hex Value | Tailwind Token | Role & Usage |
| :--- | :--- | :--- | :--- |
| **Warm Cream** | `#FDF8EC` | `bg-cream` / `text-cream` | Primary page backdrop, sidebar surface, card 01 inset |
| **Sand / Muted Beige** | `#EEE8D4` | `bg-sand` / `bg-sand-soft` (`#F6F1E2`) | Hero feature panels, contextual right-rail event tiles, subtle inputs |
| **Sand Border Hairlines** | `#E2DAC2` / `#C9BFA2` | `border-sand-line` / `border-sand-strong` | Editorial vertical/horizontal structural rules and form outlines |
| **Mustard Yellow** | `#FFBC1A` | `bg-mustard` (`#D99900` deep, `#FFF3CC` tint) | Tile 02 highlight block, sidebar bottom feature banner, completed step badges, pending review badges |
| **Lavender Purple** | `#8966BD` | `bg-lavender` (`#6C4B9E` deep, `#F0EBF8` tint) | Tile 03 hero block, active navigation icon tint, chapter progress bars, quiz gate badges, `Main.java` label |
| **Dark Charcoal** | `#2C2C2C` | `text-charcoal` (`#1F1F1F` ink, `#5E584E` muted, `#787165` subtle) | Expressive headings, body text, solid flat primary CTA buttons, dark line-art illustrations |
| **Editor Surface** | `#232325` | `bg-charcoal-editor` | Restrained practical `Main.java` workspace frame with warm cream (`#F5EFE0`) syntax legibility |
| **Semantic Status** | `#2F6B48` / `#A93A2B` | `olive` / `terracotta` | Verified pass status & integrity/error alerts (harmonized with warm cream) |

## 2. Typography Pairing (Self-Hosted)

- **Display Headings (`font-display`):** `Outfit` (`500`, `600`, `700`) with tight display tracking (`-0.03em`) and `1.12` line-height.
- **Body, Forms & Tables (`font-sans`):** `Plus Jakarta Sans` (`400`, `500`, `600`, `700`).
- **Code & Technical Identifiers (`font-mono`):** `JetBrains Mono` (`400`, `500`, `600`) with `tabular-nums`.

## 3. Unified Application Across Roles

All three roles (**Admin**, **Faculty**, **Student**) plus **Login** and **Course Workspace** share:
1. The exact `#FDF8EC` canvas, `#EEE8D4` sand hero slab, `#FFBC1A` mustard, `#8966BD` lavender, and `#2C2C2C` charcoal palette.
2. Identical slim left navigation (`216px`) with lavender active icon highlights and a bottom-left mustard contextual action card (`Review 1 Integrity Lock` for Admin, `Sign Off AI Question Drafts` for Faculty, `Dual-Gate Progression Active` for Student).
3. Sweeping top golden architectural arc (`SweepingGoldArc`) and original custom geometric SVG illustrations (`BalancedTreeLineArt`, `SchemaWireframeArt`, `ArchitecturalCodeArt`, `GovernanceLedgerArt`).
4. Flat asymmetric `8 / 4` page composition separating primary editorial workspace (directory table, AI review queue, chapter stepper, or coding lab) from contextual `#EEE8D4` right-rail dispatches via a `1px` vertical hairline.
