# Pearl screen parity checklist

Cross-screen requirements that keep the 21 mocks coherent. Per-screen visible elements and drift to avoid are in `pearl-screen-contracts.json`; `screen-index.json` lists the screens. This checklist covers design fidelity only, not Android implementation or model behaviour.

## Per-screen requirements

| Screen | Requirement |
|---|---|
| Crop | Visible Freeform, Original, 1:1, selected 4:3, More (custom and other ratios), orientation swap, straighten/reset, Suggest frame; Frame / Adjust / Markup modes; Cancel / Done. Selected 4:3 has a matching landscape crop box. |
| Search | Open query field with fine baseline; removable Asha + Aug 2026 scope chips, Filter, image query, Indexed photos + Coverage; dense 3-column results. No generic dated container. |
| Wardrobe | Items / Outfits, search, Filter, compact options overflow, six cutouts in a spacious 2-column grid, Create outfit. Physical, virtual and item source routes stay reachable. |
| All | All accessible photos in a stable equal 3-column grid, View options, floating light dock with separate AI Search, no duplicate top Search. The total count is the accessible-library count; it does not claim inaccessible Android-private storage was scanned. |

## Cross-screen sample coherence

- **Folders:** the Screenshot cover is a believable screenshot. Source labels distinguish Camera Internal from Camera SD. Only SD Camera is unavailable; other folders are Internal. Folders / Collections stay distinct.
- **Explore wardrobe preview:** shows the real inventory (linen shirt, blue jeans, double-buckle sandals).
- **Sources:** progress labels state their scope (accessible indexed photos). Partial Android photo permission, offline SD storage and thermally paused analysis are separate conditions.
- **Trash:** an expiry such as "29 days left" appears only for a verified source-specific expiry. Otherwise show the photo count and recovery details; never imply universal expiry.
- **Outfit:** exactly 3 items across builder, saved collage, method choice and generated preview. Shirt and sandals pinned, jeans selected and unpinned. The same tan double-buckle sandals appear everywhere.
- **Candidates vs inventory:** "1 of 8" review means 8 candidate observations; the approved inventory shows 6 confirmed items. Both counts coexist deliberately.
- **People:** the review selects Meera's right-hand sunglasses face (Asha is left). The correction moves the observation to Meera; it does not merge identities. Names, covers and corrections are reversible.
- **Private share:** exactly two side faces masked, Asha (center) visible, matching the selected-face controls; only the exported copy changes.
- **Exact copies:** both tiles show literally identical image content, with both source labels and one keeper visible.

## Invariants

1. All / Folders / Explore are the only permanent roots. Only root screens use the compact light dock and separate AI Search circle. Selection and editor screens replace browsing chrome with task controls.
2. All 21 route families keep their controls. Secondary actions may live in a deliberate sheet or menu, but their entry stays visible and the HTML mock exposes them.
3. Equal grid columns, uniform gutters, coherent alignment and truthful source labels outweigh ornamental scene repetition. Content is never invented to fill decorative cards.
4. Source / Cutout / Studio and Collage / AI preview distinctions hold. Generated-image labels and source links stay visible. Generation is optional; saving exact collages is independent.
5. Crop: Done saves an original-preserving recipe; Export copy is separately labelled.
6. Text, body and control type stay readable at actual mobile scale. A smaller visible dock does not mean smaller interaction targets; focus, hover and pressed states remain in the HTML control overlays.
