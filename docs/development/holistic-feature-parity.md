# Holistic feature parity: eight questions before shipping

This note records the checklist used for "people and faces in search", so a new surface starts from the
product's existing grammar instead of looking finished in isolation.

1. **Who is the one person, and what did they just fail to do?** For this slice: someone looking for a
   photo of a person, or of what that person was wearing, after a text search returned a person's name
   but no useful photos. That failure decides the first control.
2. **What one feeling in the first two seconds?** "That's the one." The person's real cover, name and
   count appear above the results without a second screen.
3. **What action follows?** Open the person, open the photo, or narrow the query. Each has a control
   on the surface (strip tap, tile tap, Hide people / Select part).
4. **What is the hook?** The same photo can be reached by the person or by the scene. The face scope
   makes the two reasons separable and reversible.
5. **Which existing surface owns this?** People owns identities, covers, counts, consent and the
   person page. Search owns query interpretation, result composition and the evidence sheet. Viewer
   owns full-screen playback and region hand-off. The feature module does not clone any of them.
6. **What states would the happy path hide?** Faces not indexed, no cover, person-only results hidden,
   image reference unavailable, region not yet drawn, region cleared, reduced motion, screen reader.
   Every one has copy and a way out before the gesture exists.
7. **What is the reversible exit?** Hide people -> Show people; a drawn region -> Clear or Whole photo;
   a reformulation or find-similar -> Back; a person page -> Back to the same query, scroll and face
   choice.
8. **What is the one moment someone retells?** The region's loose drag settles once into a padded,
   snapped band while the photo stays perfectly still. One moment, not three; everything else is
   120-200 ms and forgettable on purpose.

Use this list when adding a feature that spans surfaces. Name the owner of each fact, prove the
failure states, and keep the first entry point where the user already is. If a new surface needs a
second copy of a repo, a count, a cover resolver or a selection model, it is probably the wrong
boundary.
