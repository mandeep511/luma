# Folder and root dock polish

**Goal:** Implement the owner's chosen underline-tab candidate and refine candidate B's unified dock across All, Folders and Explore.
**Architecture:** Native Compose; one root dock, existing semantic colors, Newsreader/Figtree and draw-phase pill springs. Preserve the mixed working tree and its navigation/thumbnail fixes. Work in main as AGENTS.md directs.
**Design:** Variance 3 / motion 3 / density 5. For the owner browsing a personal library at night: calm chrome, clearly selected navigation, photos first. Reject a new brand and more floating controls. The memorable detail is the dock's existing traveling sand selection inside one quiet shell.

- [x] Replace only the folder scope switch with text tabs, a short underline and 48dp targets; allow horizontal scrolling for large fonts/localized labels.
- [x] Refine cover captions with existing item-name and caption typography, preserve overflow targets, give the first row and subsequent rows air.
- [x] Give the shared horizontal dock one 60dp surface, a 44dp selection and an inset divider before Search. Retain the owner's larger targets, rail, search ring, semantic actions, reselect, reduced motion and stable target bounds.
- [ ] Run existing dock continuity, folder screen, root scene and affected compilation checks; inspect both themes and large text. Build and check the real phone when available.
- [ ] Reconcile spec/feature docs and record precise verification limits. Independent source review after the patch.

**Parity:** All three roots use LumaRootDock. Selection belongs to the existing host; counts/covers remain repository-owned. Search remains an action, not a fourth destination. Back, reselect, scroll restoration and error/empty/loading behavior keep their owners. Large type uses the existing icon fallback; the rail stays adaptive. No new data work or animation loops.

**Review focus:** narrow windows; large type/RTL; search ring clearance; final row above dock; tab switch target stability. Visual changes use existing behavioral regression coverage rather than tests that assert cosmetic constants.
