# Creative brief: Gallery design explorations

Read this before designing anything. Then read `docs/brief.md`, the founder's original words. It is the soul of the product.

## The ambition
Gallery should make today's Apple and Google photo apps look like they're stuck in 2013. Hold it to the standard of an elite craftsman who sweats every pixel, every frame, every word, and every millisecond, someone who would rather throw away a good idea than ship an ordinary one. Don't settle for the first thought, or the bare minimum, or what everyone else does. Ask what the most inventive product designer alive would do with today's knowledge. Then add your own point of view and go one step further.

## The taste
- **Elegant, calm, confident.** The photos are the colour. Chrome recedes, and nothing is in your face.
- **Intuitive beyond Apple.** Things are where your thumb expects them. Important actions are a little more visible than utilities, but never loud or sloppy.
- **Depth without complexity.** Mass-market simple on the surface, with rewards for people who explore.
- **Uncluttered.** If an indicator or explanation would bloat the screen, find a lighter mechanism: a status line, a long-press, a progress ring that doubles as an indicator.
- **Every behaviour has a setting**, but the defaults are so good that most people never visit one.
- **Every state is designed:** resting, pressed, focused, hover, selected, loading, partial, empty, unavailable, failed, cancelled, undo, restored.

## The language (do not reinvent it, extend it)
- Pearl light theme and warm dark theme. Tokens are in `design/explorations/tokens.css`, mirroring `core/designsystem`.
- Newsreader serif is for editorial titles and dates. Figtree sans is for every control, label and body string.
- Sand for primary actions, bronze for accents, focus, progress and the AI sparkle.
- Current screens: `design/mocks/*.png` (21). Component boards: `design/system/*.png`. Spec: `docs/spec.md`. Components: `docs/design-system.md`.
- Root navigation: All / Folders / Explore dock plus a separate AI Search circle.

## Performance (top priority, also applies to prototypes)
Prototypes teach the implementation. Follow the **Performance rules** in `CLAUDE.md`:
- Live values (progress, counts, timers) update only their own text node: `textContent`, tabular figures, throttled to about 4 Hz.
- Never rebuild `innerHTML` of a container on a timer or event.
- Animate only transform and opacity.
- Check with DevTools paint flashing.
Write the Compose equivalent into your spec: leaf composable, draw-phase reads, no full-screen recomposition. A flickering or re-rendering prototype is a defect.

## Deliverables (every creative agent)
1. Skills: invoke `anthropic-skills:frontend-design`, `frontend-design:frontend-design` and `anthropic-skills:design-taste-frontend` first.
2. **HTML/CSS prototype(s)** in your own folder `design/explorations/<area>/`. Use `../tokens.css`, a 412×915 phone frame, and light/dark toggles. Make them interactive where it matters: real transitions, press states, and flows you can click through. Use realistic content and copy, never lorem ipsum. Photos: CSS gradients or tasteful abstract placeholders. Do not hotlink random images.
3. **A spec** at `docs/design/<area>.md`, so the screens can be built in Compose from it without guessing: layout in dp, tokens used, components from the design system (new ones flagged), all states, exact copy, motion, haptics, accessibility (TalkBack order, 48dp targets, font scale 1.3–2.0, reduced motion), and the edge cases.
4. Explore 2–3 directions for anything genuinely open. Recommend one and say why.
5. Stay inside your own folder and doc. Don't edit app code, `core/`, `feature/`, other agents' folders, or existing docs, except as your prompt allows.
6. Commit your own paths only: `git add <paths>`, then `git commit -- <paths>`. Never use `add -A`, `reset`, `stash` or `checkout`. Every message ends with a blank line, then exactly:
   `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`
