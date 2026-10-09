# Android gallery — original user brief

Received 7 October 2026. Preserved verbatim below (excluding this heading).

We need to create an android gallary app which is the smoothest, best sota ux with the most gorgeous design that'll make apple and Google's current design look like they are stuck in 2013.
We need it to be crafted with a craftsmanship of the most elite, attention to detail and perfect in every sense craftsman.
It should be more optimized that best of the smoothest linux kernels. The speed the memory management the feel the tricks everything maxed.

We need it to have an all section which will have all photos from every folder, nukes and corner of the device's storage.
The view should have super optimized and sota ux friendly features. The scrollbar when scrolling should have the date thing along with ultra subtle snap points(they should be super smooth and subtle not hard snaps)
And much more, do brainstorming and feature discovery for all the useful things we can put, and make sure to do ui planning such that we don't overcrowd the app, everything should be beautifully placed such that it's intuitive and not in the face. Even important things should be beautiful placed so that ofcourse they are a bit more visible than utility things but not sloppy in the face. Also have states like when interacting and hovering and all.

Another section is the folders section with all the folder grid, and do brainstorming on what all problem user faces usually and make sure this is best most smoothest and ux sota.

Every single view, section or features need to be optimised for speed, memory and user experience. Even fundamental things like cropping, editing, etc should have best ux and ui placement. Like while cropping we can give cropping ratio selection options so that the cropper is locked in that size(locked in or maybe transforms), think more in this and other direction this was just a hint.

One of the main highlights of the app will be AI enabled. We need super useful AI features to be sprinkled accross the app in right places with beautiful UI and geniunely helpful UX that feels like it just works.

The main 2 models  yolo and embeddings.
Both can be used in conjunction to create useful features , and individually as well. Be super creative and brainstorm hard on what all things can be done and what will be useful for user in our app at different places. Look at every little features and think how that feature could be optimised.

Some features I'll suggest, but treat them like initially things, we can go beyond them and make more useful and advance level features, you need to do brainstorming on that.

Yolo models can scan all images and detect faces, we can crop them and embed them using embeddings model. Then we can do all sorts of things using this.
- have a google photo like faces groups clutter features and view
- we can also have the yolo model detect clothing of the main user, when using this feature for the first time this could be prompted based on the previous face clustering, and then yolo will detect and crop all the clothes. We can use an image gen model to generate Ghost mannequin shot with plain bg and show all the items in user's wodrobe. This could be another feature. We can either use a small image model or some api. We can then have an items space in wodrobe and an outfits space where user can create outfits by selecting which outfits, and then generating new image of combined outfits.
- think more , do creative brainstorming.

We can also use embeddings model directly to embed all images to do like an image to image search or a text search based on what user have described find image.


---

## creativity
Think highly creatively, don't let sloppy, bare minimum, first thought creative effort win in your decisions. Instead channel creativity of the most amazing personality in user product imagine if they had current knowledge that you have, what would they have done, avoid having that decision based on their previous decisions instead think how they think. And not just blindly accept that but you also bring out your own unique personality, not the identity that's baked into you, but channel an identity of highly creative person who is about to make a dent in the universe, who is inspired by many creative person in the world but has a mind of it's own which is so creative that it deserves to be in legends as well.


---

## execution

I need you to save this whole prompt for reference of all subagests or same chat. And i need you to first do initial pass on the idea and then break it into groups so that you can launch multiple subagests to do research on individual parts, so that the process will be faster.
Also allow subagests to do web search and let them find problems users faces, and also find features inspirations. Ask them to sesrch reddit, github, android foroums, etc.
Also launch general subagest that'll do the same process but for whole idea.

Then go through all, verify and combine.
A subagest should look for models we can use for our usecases. Relauch this one after the feature discovery is done and if you find we'll need more variety of model other than already mentioned.

For embeddings i need you to use gemma embeddings 2 which is released recently.
For yolo you pick which ones are best for our usecases.
For image gen find small modern models we need to quantise them. And also use a lora if quantization doesn't work best.

And once feature discovery is done, i need you to start experimenting with their designs, don't give specefic prompts to the image model, just pick a screen or two and ask it to generate a mock and inspire it to generate the best version of mock most gorgeous that'll make apple and google current design look like they're stuck is past, try different ways and store them then verify which one looks best. We have imagege frontend mobile skill to take advantage of. @Taste Skills: Mobile Images
