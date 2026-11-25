/*
 * Gallery settings registry.
 * One source of truth for the prototype (index.html) and the inventory table in docs/design/settings.md
 * (generated with: node design/explorations/settings/inventory.js).
 *
 * Setting types
 *   stored:     switch, seg (inline segmented), choice (sheet), money, text, secret, list, battery, grid
 *   not stored: link (opens a page), action, danger (destructive action), info, block (custom display), system (opens Android)
 *
 * Fields
 *   k key · l label · t type · d default · v value in this mock (if it differs from the default)
 *   o options [value, label, description] · sub subtitle (string, or function(value, S) -> string)
 *   syn search synonyms · from deep-link sources · why long explanation (shown in "Why?" and search)
 *   note design note about the default · comp component · newComp true if not in core/designsystem yet
 *   avail "unavailable" reason, if the setting exists but cannot be used yet
 */
(function (root) {
  "use strict";

  const money = (n) => (n == null ? "No limit" : "$" + Number(n).toFixed(2));

  /* ---------------------------------------------------------------- pages */
  const PAGES = {
    root: { title: "Settings" },

    appearance: {
      title: "Appearance", parent: "root", icon: "appearance",
      lead: "How Gallery looks and moves. Your photos always keep their own colours.",
      sections: [
        { t: "Theme", keys: ["appearance.theme", "appearance.viewer_bg", "appearance.header_light"] },
        { t: "Photo grid", keys: ["appearance.grid_columns", "appearance.thumb_shape", "appearance.places_with_dates"] },
        { t: "Motion and touch", keys: ["appearance.motion", "appearance.haptics", "appearance.date_snap"],
          foot: "Text size follows your Android display settings." },
      ],
    },

    library: {
      title: "Library", parent: "root", icon: "library",
      lead: "Where your photos come from, how All is arranged, and what happens when you delete.",
      sections: [
        { t: "Sources", keys: ["library.sources", "library.photo_access", "library.excluded", "library.show_nomedia"] },
        { t: "All", keys: ["library.sort", "library.new_items", "library.bursts", "library.screenshots"] },
        { t: "Folders", keys: ["library.folder_sort", "library.folder_layout"] },
        { t: "Trash", keys: ["library.trash_days", "library.trash_confirm", "library.trash_open"] },
      ],
    },
    "library.sources": {
      title: "Sources", parent: "library",
      lead: "Every place Gallery looks for photos.",
      sections: [
        { t: "On this phone", keys: ["library.internal", "library.include_sd"] },
        { t: "Connected folders", keys: ["library.connected_folders", "library.add_folder"] },
        { t: "", keys: ["library.recovery"] },
      ],
    },
    "library.excluded": {
      title: "Excluded folders", parent: "library",
      lead: "Hidden from All, search, People and Wardrobe. The files stay where they are, and other apps still see them.",
      sections: [{ t: "", keys: ["library.excluded_list"] }],
    },

    editing: {
      title: "Editing & sharing", parent: "root", icon: "editing",
      lead: "Your originals are never changed unless you ask.",
      sections: [
        { t: "Edits", keys: ["edit.done", "edit.recipe_info"] },
        { t: "Exported copies", keys: ["edit.export_format", "edit.export_quality", "edit.export_details", "edit.export_location", "edit.export_folder"] },
        { t: "Crop", keys: ["edit.straighten_snap", "edit.crop_grid", "edit.suggest_frame", "edit.pinned_ratios"] },
        { t: "Sharing", keys: ["share.remove_location", "share.camera_details", "share.suggest_hide_faces", "share.size"] },
      ],
    },

    ai: {
      title: "AI & search", parent: "root", icon: "ai",
      sections: [
        { t: "", keys: ["ai.status"] },
        { t: "Understanding", keys: ["ai.understanding", "ai.read_text", "ai.text_languages", "ai.object_actions"] },
        { t: "People", keys: ["ai.people"] },
        { t: "Speed", keys: ["ai.anticipate"] },
        { t: "AI-made images", keys: ["ai.provenance"] },
        { t: "Fine-tuning", more: true, keys: ["ai.precision", "ai.model_downloads", "ai.models"] },
      ],
    },
    "ai.understanding": {
      title: "Photo understanding", parent: "ai",
      lead: "Gallery reads your photos on this phone so you can search them. It steps aside the moment you touch the screen.",
      sections: [
        { t: "", keys: ["ai.understand_enabled"] },
        { t: "When it works", keys: ["ai.keep_going_away", "ai.charging_only", "ai.battery_floor"] },
        { t: "", keys: ["ai.finish_now"],
          foot: "It always pauses while you use Gallery, when the phone is warm, below 20% battery, and when battery saver is on." },
      ],
    },
    "ai.people": {
      title: "People & faces", parent: "ai",
      lead: "Face groups are made on this phone. Face data is never uploaded and never used by other features.",
      sections: [
        { t: "", keys: ["ai.faces", "people.nearby"] },
        { t: "", keys: ["ai.this_is_me", "ai.hidden_people"] },
        { t: "", keys: ["ai.delete_faces"] },
      ],
    },
    "ai.models": {
      title: "Models on this phone", parent: "ai",
      lead: "The small programs that understand your photos. All of them run offline.",
      sections: [{ t: "", keys: ["ai.models_list"] }],
    },
    "ai.provenance": {
      title: "AI info", parent: "ai",
      lead: "How Gallery tells you an image was made or edited with AI.",
      sections: [
        { t: "", keys: ["ai.prov_marker", "ai.prov_credentials", "ai.prov_estimates"],
          foot: "Gallery adds no marks or labels to images it makes. It keeps its own record instead, shown in Details." },
      ],
    },

    wardrobe: {
      title: "Wardrobe", parent: "root", icon: "wardrobe",
      lead: "Your clothes, the photos they came from, and optional AI previews.",
      sections: [
        { t: "Previews", keys: ["wardrobe.generation", "wardrobe.reference"] },
        { t: "Items", keys: ["wardrobe.person", "wardrobe.scan_new"] },
      ],
    },
    gen: {
      title: "Image generation", parent: "wardrobe",
      sections: [
        { t: "", keys: ["gen.enabled"] },
        { t: "Where previews are made", keys: ["gen.where", "gen.prefer_remote", "gen.providers", "gen.add_provider"] },
        { t: "Spending", keys: ["gen.spend"] },
        { t: "When something changes", keys: ["gen.switch_auto", "gen.queue_network", "gen.notify_ready"] },
        { t: "What is sent", keys: ["gen.disclosure", "gen.upload_size", "gen.keys_unlock", "gen.activity"],
          foot: "Gallery goes online only when you make a preview or download a model, and to send diagnostics if you set up your own collector." },
      ],
    },
    provider: { title: "Provider", parent: "gen", dynamic: true },
    "gen.activity": { title: "Activity", parent: "gen", lead: "What was sent, to whom, and what it cost. Kept on this phone only.", sections: [{ t: "", keys: ["gen.activity_list"] }] },

    reference: { title: "Reference photo", parent: "wardrobe", dynamic: true },

    privacy: {
      title: "Privacy & data", parent: "root", icon: "privacy",
      sections: [
        { t: "", keys: ["privacy.promise"] },
        { t: "Diagnostics", keys: ["privacy.diagnostics", "privacy.collector", "privacy.export_file", "privacy.delete_diagnostics"] },
        { t: "Search", keys: ["privacy.search_history", "privacy.clear_searches"] },
        { t: "Storage", keys: ["privacy.storage"] },
        { t: "Also about your data", keys: ["xlink.faces", "xlink.keys", "xlink.activity"] },
      ],
    },
    "privacy.collector": {
      title: "Your own collector", parent: "privacy",
      lead: "Send diagnostics to an OpenTelemetry collector you run. Nothing is sent until a test succeeds.",
      sections: [
        { t: "Connection", keys: ["collector.endpoint", "collector.headers", "collector.test"] },
        { t: "Sending", keys: ["collector.network", "collector.device_model", "collector.reset_id"] },
        { t: "", keys: ["collector.remove"] },
      ],
    },
    storage: { title: "Storage & cache", parent: "privacy", dynamic: true },

    about: {
      title: "About Gallery", parent: "root", icon: "about",
      sections: [
        { t: "", keys: ["about.version", "about.licenses", "about.privacy"] },
        { t: "", keys: ["about.labs"] },
        { t: "", keys: ["about.reset_all"] },
      ],
    },
    "about.licenses": { title: "Licenses", parent: "about", dynamic: true },
    labs: {
      title: "Labs", parent: "about",
      lead: "Tools for testing Gallery. They can slow it down or use more battery.",
      sections: [
        { t: "", keys: ["labs.diagnostics", "labs.debug_level", "labs.ml_overlay", "labs.single_process", "labs.local_generation", "labs.cutout_glow"] },
        { t: "", keys: ["labs.hide"] },
      ],
    },
    changed: { title: "Changed settings", parent: "root", dynamic: true },
  };

  /* ------------------------------------------------------------- settings */
  const S = [
    /* Appearance */
    { k: "appearance.theme", l: "Theme", t: "seg", d: "system",
      o: [["system", "Match Android"], ["light", "Light"], ["dark", "Dark"]],
      syn: ["dark mode", "night mode", "light mode", "colours", "colors", "black"], comp: "LumaThemePicker", newComp: true },
    { k: "appearance.viewer_bg", l: "Viewer background", t: "choice", d: "dark",
      o: [["dark", "Always dark", "Photos read best on a dark surround"], ["theme", "Match theme"]],
      syn: ["black background", "photo viewer"] },
    { k: "appearance.header_light", l: "Soft light in headers", t: "switch", d: true,
      sub: "A faint, still light behind page titles", syn: ["background", "motif", "decoration"] },
    { k: "appearance.grid_columns", l: "Photos per row", t: "grid", d: 3, v: 4,
      o: [[3, "3"], [4, "4"], [5, "5"], [7, "7"]],
      sub: (v) => v + " per row. Pinch the grid to change it any time.",
      syn: ["density", "grid size", "columns", "thumbnail size", "bigger", "smaller", "zoom"],
      from: ["All > View options > Photos per row"], comp: "LumaGridDensityPicker", newComp: true },
    { k: "appearance.thumb_shape", l: "Thumbnail shape", t: "seg", d: "square",
      o: [["square", "Square"], ["full", "Whole photo"]],
      syn: ["aspect ratio", "crop thumbnails", "fit"], from: ["All > View options"] },
    { k: "appearance.places_with_dates", l: "Places next to dates", t: "switch", d: true,
      sub: "24 Aug 2026 · Goa", syn: ["location", "date headers"] },
    { k: "appearance.motion", l: "Motion", t: "choice", d: "system",
      o: [["system", "Match Android", "Follows Remove animations in Android settings"],
          ["reduced", "Less motion", "Fades instead of movement. Gestures stay just as fast."]],
      syn: ["animation", "reduce motion", "transitions", "accessibility"],
      note: "The founder brief implies a 'Full motion' override. Dropped: overriding Android's Remove animations is an accessibility regression." },
    { k: "appearance.haptics", l: "Haptics", t: "switch", d: true,
      sub: "Light ticks when you scrub dates, straighten and switch things", syn: ["vibration", "vibrate", "feedback"] },
    { k: "appearance.date_snap", l: "Gentle date snapping", t: "switch", d: true,
      sub: "Dragging the date rail slowly settles on month starts", syn: ["scrubber", "scroll bar", "snap points"],
      from: ["All > date rail (long-press the date pill)"] },

    /* Library */
    { k: "library.sources", l: "Sources", t: "link", link: "library.sources",
      sub: (v, St) => "Internal storage · " + St.folders.length + " connected folder" + (St.folders.length === 1 ? "" : "s") + " · SD card unavailable",
      syn: ["folders", "sd card", "storage", "usb"], from: ["Sources and recovery (screen 18)", "All > View options > Sources"] },
    { k: "library.photo_access", l: "Photo access", t: "system", sub: "Selected photos · Android shows Gallery 1,204 photos",
      action: "Manage access", syn: ["permission", "allow all photos", "partial access"], from: ["Sources and recovery > Manage access"] },
    { k: "library.excluded", l: "Excluded folders", t: "link", link: "library.excluded",
      sub: (v, St) => St.excluded.length ? St.excluded.length + " folders hidden from All, search and AI" : "None",
      syn: ["hide folder", "exclude", "blacklist"], from: ["Folders > folder menu > Exclude"] },
    { k: "library.show_nomedia", l: "Show folders hidden by .nomedia", t: "switch", d: false,
      sub: "Other apps hid these on purpose. Showing them affects Gallery only.", syn: ["nomedia", "hidden folders"] },
    { k: "library.sort", l: "Sort All by", t: "choice", d: "taken",
      o: [["taken", "Date taken"], ["added", "Date added"], ["modified", "Date modified"]],
      syn: ["order", "chronological"], from: ["All > View options > Sort"] },
    { k: "library.new_items", l: "New photos while you browse", t: "choice", d: "wait",
      o: [["wait", "Wait for me", "A quiet New photos button appears. Your place doesn't move."], ["now", "Add them right away"]],
      syn: ["jump", "refresh", "imports"] },
    { k: "library.bursts", l: "Bursts", t: "choice", d: "stack",
      o: [["stack", "Stack them", "One cover. Open it to see every shot."], ["all", "Show every shot"]], syn: ["burst photos", "similar"] },
    { k: "library.screenshots", l: "Screenshots in All", t: "switch", d: true,
      sub: "Off keeps them in their folder only", syn: ["hide screenshots"] },
    { k: "library.folder_sort", l: "Sort folders by", t: "choice", d: "recent",
      o: [["recent", "Recently updated"], ["name", "Name"], ["count", "Number of photos"], ["size", "Size"]],
      from: ["Folders > Options"] },
    { k: "library.folder_layout", l: "Folder layout", t: "seg", d: "flat",
      o: [["flat", "Flat"], ["tree", "Nested"]], syn: ["hierarchy", "tree", "subfolders"], from: ["Folders > Options"] },
    { k: "library.trash_days", l: "Keep deleted items for", t: "choice", d: 30,
      o: [[7, "7 days"], [15, "15 days"], [30, "30 days"], [60, "60 days"]],
      sub: (v) => v + " days on SD cards and connected folders. Android keeps its own trash for 30 days.",
      syn: ["trash", "bin", "recycle", "retention", "recently deleted"], from: ["Trash > Options"],
      why: "Photos in internal storage use Android's trash, which empties itself after 30 days. Gallery can't change that. For SD cards and connected folders Gallery keeps its own trash, and this is how long it waits." },
    { k: "library.trash_confirm", l: "Ask before moving to trash", t: "switch", d: false,
      sub: "You can always Undo, and restore from Trash", syn: ["confirm delete"] },
    { k: "library.trash_open", l: "Open Trash", t: "action", sub: "38 items · 1.2 GB still on this phone", syn: ["bin", "deleted"] },
    { k: "library.internal", l: "Internal storage", t: "info", sub: "142 GB available of 256 GB · 47,102 photos" },
    { k: "library.include_sd", l: "SD card", t: "switch", d: true, sub: "Unavailable now. Its 1,420 photos stay listed.", syn: ["external card", "removable"] },
    { k: "library.connected_folders", l: "Connected folders", t: "list", d: [], v: ["Scans"],
      syn: ["saf", "document folder", "usb drive"], comp: "LumaRemovableRow", newComp: true },
    { k: "library.add_folder", l: "Connect a folder", t: "action", sub: "Pick a folder Android doesn't show to galleries" },
    { k: "library.recovery", l: "Sources and recovery", t: "action", sub: "Find out why a photo is missing" },
    { k: "library.excluded_list", l: "Excluded folders", t: "list", d: [], v: ["Telegram Stickers", "Screen recordings"] },

    /* Editing & sharing */
    { k: "edit.done", l: "When you tap Done", t: "choice", d: "recipe",
      o: [["recipe", "Keep the original", "Edits are saved in Gallery and can be undone any time"],
          ["copy", "Keep the original and save a copy", "A new edited file appears next to the original"]],
      syn: ["save edits", "overwrite", "non-destructive", "replace file"], from: ["Editor > Done (long-press)"] },
    { k: "edit.recipe_info", l: "", t: "info",
      sub: "Other apps see your originals without Gallery's edits. If you uninstall Gallery, edits you didn't export are lost." },
    { k: "edit.export_format", l: "Format", t: "choice", d: "same",
      o: [["same", "Same as the original", "RAW photos export as JPEG"], ["jpeg", "JPEG"], ["heif", "HEIF", "Smaller files, fewer apps open them"], ["png", "PNG", "Largest, no quality loss"]],
      syn: ["export", "file type", "heic", "jpg"], from: ["Editor > Export copy > Format"] },
    { k: "edit.export_quality", l: "Quality", t: "choice", d: "high",
      o: [["high", "High", "Best for printing and editing later"], ["standard", "Standard", "About half the size"], ["small", "Smaller", "For messages"]],
      syn: ["compression", "file size"] },
    { k: "edit.export_details", l: "Keep photo details", t: "switch", d: true, sub: "Date, camera and settings", syn: ["exif", "metadata"] },
    { k: "edit.export_location", l: "Keep location", t: "switch", d: true, sub: "Exported copies only. Sharing has its own setting.", syn: ["gps", "geotag"] },
    { k: "edit.export_folder", l: "Save copies to", t: "choice", d: "beside",
      o: [["beside", "Next to the original"], ["gallery", "Pictures > Gallery"]], syn: ["export folder", "destination"] },
    { k: "edit.straighten_snap", l: "Pause at 0° when straightening", t: "switch", d: true, syn: ["level", "horizon", "detent"] },
    { k: "edit.crop_grid", l: "Grid lines", t: "choice", d: "adjusting",
      o: [["adjusting", "While adjusting"], ["always", "Always"], ["never", "Never"]], syn: ["rule of thirds", "guides"] },
    { k: "edit.suggest_frame", l: "Suggest frame", t: "switch", d: true,
      sub: "Offers Keep everyone, Subject and Composition. Never changes your crop on its own.", syn: ["auto crop", "smart crop"] },
    { k: "edit.pinned_ratios", l: "Pinned ratios", t: "list", d: [], v: ["4:5"],
      sub: (v) => (v && v.length ? v.join(", ") + " · shown first in Crop" : "None"), syn: ["aspect ratio", "4:5", "16:9", "presets"],
      from: ["Crop > More > Pin"] },
    { k: "share.remove_location", l: "Remove location when sharing", t: "switch", d: true,
      sub: "Your original keeps it", syn: ["gps", "privacy", "geotag", "share safely"], from: ["Share safely (screen 11)"] },
    { k: "share.camera_details", l: "Remove camera details when sharing", t: "switch", d: false, sub: "Camera model, lens and settings", syn: ["exif", "metadata"] },
    { k: "share.suggest_hide_faces", l: "Suggest faces to hide", t: "switch", d: true,
      sub: "Share safely marks faces you might cover. Nothing is hidden until you choose.", syn: ["blur faces", "redact", "privacy"] },
    { k: "share.size", l: "Share size", t: "choice", d: "original", v: "large",
      o: [["original", "Original"], ["large", "Large · 2048 px"], ["medium", "Medium · 1280 px"]],
      syn: ["resize", "compress", "smaller"], from: ["Share safely > More options"] },

    /* AI & search */
    { k: "ai.status", l: "Search status", t: "block", comp: "LumaReadinessHeader", newComp: true },
    { k: "ai.understanding", l: "Photo understanding", t: "link", link: "ai.understanding",
      sub: (v, St) => St.values["ai.charging_only"] ? "Only while charging" : "First pass while charging, then on battery above " + St.values["ai.battery_floor"] + "%",
      syn: ["indexing", "background", "scan", "battery", "analysis"],
      from: ["Search > coverage line", "Indexing notification > Settings", "Sources and recovery > Photo understanding"] },
    { k: "ai.understand_enabled", l: "Understand my photos", t: "switch", d: true,
      sub: "Search, Documents and Find similar need this. Runs on this phone.", syn: ["indexing", "ai off", "turn off ai"],
      why: "Turning this off stops new work. What's already understood stays until you delete it in Storage & cache." },
    { k: "ai.keep_going_away", l: "Keep going after you leave Gallery", t: "switch", d: true,
      sub: "Works quietly in the background. Finish now shows progress in notifications", syn: ["background", "foreground service", "notification"] },
    { k: "ai.charging_only", l: "Only while charging", t: "switch", d: false,
      syn: ["battery", "charger", "power", "plugged in"], from: ["Indexing notification > Only while charging"] },
    { k: "ai.battery_floor", l: "On battery, keep going above", t: "battery", d: 50,
      o: [[20], [30], [40], [50], [60], [70], [80], [90]],
      sub: (v) => "After the first pass, keeps going until the battery reaches " + v + "%, then waits for a charger",
      syn: ["battery", "threshold", "drain", "percent", "power"], from: ["Search > coverage > Paused", "Indexing notification"],
      comp: "LumaBatteryThreshold", newComp: true,
      note: "Decided (ml-runtime §4.4, §15 D2): the first full index waits for a charger; the threshold applies to top-ups after it completes." },
    { k: "ai.finish_now", l: "Finish now while charging", t: "action", sub: "312 photos left · about 6 minutes", syn: ["speed up", "index now"] },
    { k: "ai.read_text", l: "Read text in photos", t: "switch", d: true,
      sub: "Search receipts, screenshots and signs by their words", syn: ["ocr", "text recognition", "copy text"] },
    { k: "ai.text_languages", l: "Text languages", t: "choice", d: "device",
      o: [["device", "Same as your phone", "English and Hindi"], ["latin", "Latin scripts only", "Smaller and faster"]],
      syn: ["ocr language", "hindi", "devanagari", "script"] },
    { k: "ai.object_actions", l: "Things you touch in the viewer", t: "switch", d: true,
      sub: "Touch and hold a shirt, a dog or a lamp to find similar photos", syn: ["point to find", "find similar", "objects"] },
    { k: "ai.people", l: "People & faces", t: "link", link: "ai.people",
      sub: (v, St) => St.values["ai.faces"] ? "On · 14 people · this is you: " + St.values["ai.this_is_me"] : "Off",
      syn: ["faces", "face recognition", "people groups"], from: ["People (first open)", "Wardrobe setup", "Reference picker"] },
    { k: "ai.faces", l: "Group faces", t: "switch", d: false, v: true,
      sub: "Finds the same person across your photos. Turning it off deletes nothing.",
      syn: ["face recognition", "biometric", "consent"], from: ["People (first open)", "Reference picker > suggestions"],
      note: "Off until the user agrees in People. The default is consent, not a preference." },
    { k: "people.nearby", l: "Nearby photos", t: "switch", d: false,
      sub: "Also show photos from moments with a person when their face isn't visible.",
      syn: ["nearby", "moments", "context", "time", "no face"], from: ["People > More"] },
    { k: "ai.this_is_me", l: "This is me", t: "choice", d: null, v: "Asha",
      o: [[null, "Not chosen"], ["Asha", "Asha"], ["Rohan", "Rohan"], ["Meera", "Meera"]],
      sub: (v) => (v ? v + " · used for Wardrobe and reference suggestions" : "Not chosen"), syn: ["me", "my face", "self"] },
    { k: "ai.hidden_people", l: "Hidden people", t: "list", d: [], v: ["Unnamed · 3 photos", "Unnamed · 2 photos"],
      sub: (v) => (v && v.length ? v.length + " hidden from People" : "None") },
    { k: "ai.delete_faces", l: "Delete face data", t: "danger", sub: "Removes face groups and names for 14 people. Photos stay.",
      syn: ["remove faces", "forget faces", "biometric"] },
    { k: "ai.anticipate", l: "Anticipate actions", t: "switch", d: true,
      sub: "Gets search and editing ready a moment before you need them",
      why: "When your finger touches Search, Gallery starts loading what search needs, so results appear sooner. It uses a little battery, and turns itself off when its guesses are often wrong.",
      syn: ["predictive", "preload", "speed", "faster", "warm"] },
    { k: "ai.provenance", l: "AI info", t: "link", link: "ai.provenance",
      sub: (v, St) => ({ verified: "Marked when it's certain", labelled: "Marked when certain or labelled", never: "Never marked in the grid" })[St.values["ai.prov_marker"]],
      syn: ["ai generated", "content credentials", "c2pa", "synthid", "provenance", "fake"], from: ["Viewer > Details > AI info"] },
    { k: "ai.prov_marker", l: "Mark AI images in the grid", t: "choice", d: "verified",
      o: [["verified", "When it's certain", "Images made in Gallery, and images with valid Content Credentials"],
          ["labelled", "Also when labelled", "Includes unsigned labels, which anyone can edit"],
          ["never", "Never", "Details still shows AI info"]],
      syn: ["badge", "glyph", "ai marker"], from: ["Viewer > Details > AI info"] },
    { k: "ai.prov_credentials", l: "Check Content Credentials", t: "switch", d: true,
      sub: "Reads signed labels inside files. Nothing is uploaded.", syn: ["c2pa", "signature"] },
    { k: "ai.prov_estimates", l: "Estimate when there are no credentials", t: "switch", d: false,
      sub: "Looks for visual patterns. Can be wrong.", avail: "Not available yet", syn: ["classifier", "detect ai"] },
    { k: "ai.precision", l: "Search precision", t: "choice", d: "standard",
      o: [["standard", "Standard", "14 MB for your library. Finds almost everything High does."], ["high", "High", "28 MB. Slightly better at hard searches."]],
      syn: ["accuracy", "vector", "embedding", "quality"],
      note: "Per ml-runtime D4 this only needs to exist if 256-D misses the 97% recall gate. Kept behind Fine-tuning so most people never meet it." },
    { k: "ai.model_downloads", l: "Download models", t: "seg", d: "wifi",
      o: [["wifi", "Wi-Fi only"], ["any", "Any network"]], syn: ["mobile data", "cellular", "download"],
      from: ["Model download prompt > Change"] },
    { k: "ai.models", l: "Models on this phone", t: "link", link: "ai.models", syn: ["embeddinggemma", "yolo", "ocr model", "rfdetr", "pp-ocr"] },
    { k: "ai.models_list", l: "Models", t: "block" },

    /* Wardrobe */
    { k: "wardrobe.generation", l: "Image generation", t: "link", link: "gen",
      sub: (v, St) => (St.values["gen.enabled"] ? St.providers.filter((p) => p.kind !== "local")[0].name + " · " + money(St.spent) + " of " + money(St.values["gen.monthly_cap"]) + " this month" : "Off"),
      syn: ["ai preview", "generate", "openrouter", "openai", "gemini", "api"], from: ["Generation choice (screen 19)"] },
    { k: "wardrobe.reference", l: "Reference photo", t: "link", link: "reference",
      sub: (v, St) => (St.ref.full ? (St.ref.face ? "Full body and face" : "Full body") + " · " + (St.values["reference.include_default"] ? "included by default" : "not included by default") : "Not added"),
      syn: ["photo of me", "on you", "try on", "selfie"], from: ["Reference sheet > Manage in settings", "Wardrobe setup > Skip"] },
    { k: "wardrobe.person", l: "Whose wardrobe", t: "choice", d: null, v: "Asha",
      o: [["Asha", "Asha"], ["Rohan", "Rohan"], ["manual", "Chosen photos only"]], syn: ["owner"] },
    { k: "wardrobe.scan_new", l: "Look for clothes in new photos", t: "switch", d: true,
      sub: "New finds wait in Review. Nothing is added without you.", syn: ["auto detect", "clothing"] },

    /* Image generation */
    { k: "gen.enabled", l: "AI previews", t: "switch", d: true,
      sub: "Optional pictures of outfits. Collages and cutouts work without them.", syn: ["turn off generation", "image gen"] },
    { k: "gen.where", l: "Where previews are made", t: "block", comp: "LumaRouteSummary", newComp: true },
    { k: "gen.prefer_remote", l: "Prefer an online provider over this phone", t: "switch", d: false,
      syn: ["remote", "cloud", "local", "on-device"], note: "Forced on (and explained) when the phone isn't eligible for on-device generation (D6)." },
    { k: "gen.providers", l: "Providers", t: "list", comp: "LumaReorderList", newComp: true, syn: ["api", "endpoint", "openrouter", "server", "order"] },
    { k: "gen.add_provider", l: "Add provider", t: "action", syn: ["new endpoint", "api key", "openai", "gemini", "self-hosted", "ollama", "comfyui"] },
    { k: "gen.spend", l: "Spending", t: "block", comp: "LumaSpendSentence", newComp: true },
    { k: "gen.ask_above", l: "Ask before a preview costs more than", t: "money", d: 0.25,
      o: [[0.1], [0.25], [0.5], [1]], syn: ["cost", "price", "confirm", "budget", "threshold"], from: ["Cost confirm card > Change limit"] },
    { k: "gen.monthly_cap", l: "Monthly limit", t: "money", d: null, v: 5,
      o: [[null], [2], [5], [10], [20]], syn: ["budget", "cap", "spending limit", "money"], from: ["First-use offer", "Cost confirm card > Change limit"],
      note: "Decided (generation-providers §7): offered on first use, never silently on; the offer pre-selects $5.00 so accepting is one tap, and the person can change it." },
    { k: "gen.switch_auto", l: "Switch automatically when a provider fails", t: "switch", d: false,
      sub: "Off: Gallery asks first. It never changes what you asked for.", syn: ["fallback", "failover", "retry"] },
    { k: "gen.queue_network", l: "Send queued previews", t: "seg", d: "wifi",
      o: [["wifi", "Wi-Fi only"], ["any", "Any network"]], syn: ["mobile data", "offline", "queue", "cellular"],
      from: ["Queued preview chip > Change", "Queued preview notification > Network settings"] },
    { k: "gen.notify_ready", l: "Tell me when a preview is ready", t: "switch", d: true, syn: ["notification"] },
    { k: "gen.disclosure", l: "What gets uploaded", t: "action", sub: "Item cutouts, and your reference photo when you include it", syn: ["privacy", "upload", "data"] },
    { k: "gen.upload_size", l: "Upload size", t: "choice", d: 1024,
      o: [[1024, "Standard · 1024 px"], [1536, "Detailed · 1536 px", "Sharper fabric. Some providers charge more."]], syn: ["resolution", "fidelity"] },
    { k: "gen.keys_unlock", l: "Require screen unlock to use keys", t: "switch", d: false,
      sub: "Keys are always encrypted on this phone", syn: ["api key", "security", "keystore", "biometric"] },
    { k: "gen.activity", l: "Activity", t: "link", link: "gen.activity", sub: "14 previews this month · $0.84", syn: ["history", "log", "what did i send"] },
    { k: "gen.activity_list", l: "Activity", t: "block" },

    /* Provider (per provider, key pattern provider.<id>.<field>) */
    { k: "provider.name", l: "Name", t: "text", d: "(format name)", syn: ["rename provider"] },
    { k: "provider.base_url", l: "Address", t: "text", d: "(preset for OpenAI, OpenRouter, Gemini; blank for custom)", syn: ["base url", "endpoint", "host"] },
    { k: "provider.api_key", l: "API key", t: "secret", d: "", syn: ["token", "key", "secret"], from: ["Generation choice > Key rejected > Open provider settings"] },
    { k: "provider.model", l: "Model", t: "choice", d: "(provider's recommended)", syn: ["gemini", "flux", "gpt-image"] },
    { k: "provider.test", l: "Test connection", t: "action", comp: "LumaCheckSequence", newComp: true, syn: ["check", "verify"] },
    { k: "provider.enabled", l: "Use this provider", t: "switch", d: true },
    { k: "provider.monthly_cap", l: "Limit for this provider", t: "money", d: null, syn: ["budget"] },
    { k: "provider.cleartext_ok", l: "Unencrypted server on my network", t: "switch", d: false, sub: "Asked once for http:// addresses on your network", syn: ["http", "lan", "insecure"] },
    { k: "provider.trust_ca", l: "Trust my own certificate", t: "switch", d: false, syn: ["self-signed", "certificate", "tls"] },
    { k: "provider.edits", l: "Server edits images", t: "switch", d: false, sub: "Custom servers only" },
    { k: "provider.several", l: "Server accepts several images", t: "switch", d: false, sub: "Custom servers only. Outfits need it." },
    { k: "provider.remove", l: "Remove provider", t: "danger", sub: "Deletes its key. Previews you saved stay." },

    /* Reference photo (screen 23) */
    { k: "reference.slots", l: "Reference photos", t: "list", d: [], v: ["Full body", "Face close-up"], comp: "LumaReferenceSlots", newComp: true,
      syn: ["full body", "face close-up", "second angle"] },
    { k: "reference.include_default", l: "Include in previews by default", t: "switch", d: true,
      sub: "You can still switch it off for any preview", syn: ["on you", "default"], from: ["Reference sheet > Manage in settings"] },
    { k: "reference.update_after", l: "Suggest updating after", t: "choice", d: 12,
      o: [[0, "Never"], [6, "6 months"], [12, "12 months"], [24, "24 months"]], syn: ["stale", "old photo", "reminder"] },
    { k: "reference.uploaded", l: "What gets uploaded", t: "action", sub: "Your reference and the item cutouts, only when included" },
    { k: "reference.remove", l: "Remove reference", t: "danger", sub: "Previews made on you can be removed too" },
    { k: "reference.delete_previews", l: "Also delete previews made on you", t: "switch", d: false, sub: "Shown in the Remove dialog" },

    /* Privacy & data */
    { k: "privacy.promise", l: "Promise", t: "block", comp: "LumaPromiseHeader", newComp: true },
    { k: "privacy.diagnostics", l: "Diagnostics data", t: "seg", d: "full",
      o: [["off", "Off", "Nothing is recorded"], ["basic", "Basic", "Speed, crashes and errors"], ["full", "Full", "Everything Basic has, plus detail that finds slow screens"]],
      sub: (v) => (v === "off" ? "Nothing is recorded" : "Numbers only, never photos, names or places. Stays on this phone."),
      syn: ["telemetry", "analytics", "crash reports", "tracking", "metrics"], from: ["Diagnostics > Level"],
      note: "D14 sets Full as the release default. Fine because it is local-only, but the word 'Full' on a privacy page alarms; the subtitle must carry 'stays on this phone'." },
    { k: "privacy.collector", l: "Send to your own collector", t: "link", link: "privacy.collector",
      sub: (v, St) => (St.collector.endpoint ? (St.collector.ok ? "Sending every 6 hours to " + St.collector.host : "Not tested yet") : "Off"),
      syn: ["otlp", "opentelemetry", "export", "prometheus", "grafana"] },
    { k: "privacy.export_file", l: "Export diagnostics file", t: "action", sub: "Save or share a .lumatel file", syn: ["bundle", "debug file", "bug report"] },
    { k: "privacy.delete_diagnostics", l: "Delete diagnostics data", t: "danger", sub: "2.1 MB recorded since 2 Sep", syn: ["clear telemetry"] },
    { k: "privacy.search_history", l: "Remember recent searches", t: "switch", d: true, syn: ["history", "queries"] },
    { k: "privacy.clear_searches", l: "Clear recent searches", t: "action", sub: "12 searches", syn: ["delete history"] },
    { k: "privacy.storage", l: "Storage used by Gallery", t: "block", syn: ["space", "cache", "size", "free up"] },
    { k: "xlink.faces", l: "Face data", t: "link", link: "ai.people", target: "ai.delete_faces", sub: "In AI & search > People & faces" },
    { k: "xlink.keys", l: "Provider keys", t: "link", link: "gen", target: "gen.keys_unlock", sub: "In Wardrobe > Image generation" },
    { k: "xlink.activity", l: "What previews sent", t: "link", link: "gen.activity", sub: "In Wardrobe > Image generation" },
    { k: "collector.endpoint", l: "Collector address", t: "text", d: "", syn: ["otlp endpoint", "url"] },
    { k: "collector.headers", l: "Headers", t: "secret", d: "", sub: "For example a bearer token. Stored encrypted.", syn: ["authorization", "token"] },
    { k: "collector.test", l: "Test connection", t: "action", comp: "LumaCheckSequence" },
    { k: "collector.network", l: "Send", t: "seg", d: "wifi", o: [["wifi", "Wi-Fi only"], ["any", "Any network"]], sub: "Every 6 hours, when the battery isn't low" },
    { k: "collector.device_model", l: "Include phone model", t: "switch", d: false, sub: "Helps compare devices. Off sends only Android version and memory size." },
    { k: "collector.reset_id", l: "Reset install ID", t: "action", sub: "Your collector will see this phone as new" },
    { k: "collector.remove", l: "Stop sending and remove", t: "danger" },

    /* Storage & cache */
    { k: "storage.thumb_cap", l: "Thumbnail space", t: "choice", d: "auto",
      o: [["auto", "Automatic", "Grows when there's room, shrinks when space is low"], [256, "256 MB"], [512, "512 MB"], [1024, "1 GB"]],
      syn: ["cache size", "thumbnails"] },
    { k: "storage.preview_cap", l: "Space for unsaved previews", t: "choice", d: 500,
      o: [[250, "250 MB"], [500, "500 MB"], [1000, "1 GB"]], sub: (v) => "Up to " + (v >= 1000 ? "1 GB" : v + " MB") + ". Saved previews are never removed.", syn: ["generated cache"] },
    { k: "storage.clear_thumbs", l: "Clear thumbnails", t: "action", syn: ["clear cache", "free up space"] },
    { k: "storage.clear_previews", l: "Clear unsaved previews", t: "action" },
    { k: "storage.rebuild_index", l: "Rebuild search index", t: "action", syn: ["reindex", "search broken"] },
    { k: "storage.remove_models", l: "Remove downloaded models", t: "danger", syn: ["delete models"] },
    { k: "storage.empty_trash", l: "Empty trash", t: "danger", syn: ["delete permanently", "bin"] },

    /* About and Labs */
    { k: "about.version", l: "Version", t: "action", sub: "0.1.0 (Oct 2026)", syn: ["build", "update", "labs", "developer"] },
    { k: "about.licenses", l: "Licenses", t: "link", link: "about.licenses", sub: "Fonts, models and open-source code", syn: ["ofl", "open source", "attribution", "credits", "agpl", "apache"] },
    { k: "about.privacy", l: "How Gallery handles your data", t: "link", link: "privacy" },
    { k: "about.labs", l: "Labs", t: "link", link: "labs", sub: "Diagnostics and testing tools", hidden: true },
    { k: "about.reset_all", l: "Reset all settings", t: "danger", syn: ["factory", "defaults", "restore defaults"] },
    { k: "labs.diagnostics", l: "Diagnostics", t: "action", sub: "Frames, memory, AI work and errors", syn: ["telemetry", "performance", "jank"] },
    { k: "labs.debug_level", l: "Debug diagnostics", t: "switch", d: false, sub: "Records every frame. Turns itself off after 30 minutes." },
    { k: "labs.ml_overlay", l: "AI activity overlay", t: "switch", d: false, sub: "Live lanes, queue and memory over the app" },
    { k: "labs.single_process", l: "Run AI inside the app process", t: "switch", d: false, sub: "For testing. A model crash can close Gallery." },
    { k: "labs.local_generation", l: "Try on-device generation", t: "switch", d: false, sub: "Research build. Needs 12 GB and a passing speed check." },
    // One-line reason: the glow is a promise the matte cannot support until the 200-photo gate
    // calibration reaches precision >= 0.90 at recall >= 0.50. Off by default; a study switch.
    { k: "labs.cutout_glow", l: "Cutout hint glow", t: "switch", d: false, sub: "Shows a brief outline when a photo has an obvious subject. Research build: not calibrated yet." },
    { k: "labs.hide", l: "Hide Labs", t: "action" },
  ];

  const BY = {};
  S.forEach((s, i) => { s.i = i; BY[s.k] = s; });

  /* -------------------------------------------------------- mock content */
  function initialState() {
    const values = {};
    S.forEach((s) => {
      if (["switch", "seg", "choice", "money", "battery", "grid", "list", "text", "secret"].includes(s.t)) {
        values[s.k] = "v" in s ? JSON.parse(JSON.stringify(s.v)) : JSON.parse(JSON.stringify(s.d === undefined ? null : s.d));
      }
    });
    return {
      values,
      folders: ["Scans"],
      excluded: ["Telegram Stickers", "Screen recordings"],
      spent: 0.84,
      providers: [
        { id: "openrouter", name: "OpenRouter", kind: "openrouter", base: "https://openrouter.ai/api/v1", key: "sk-or-v1-••••••••7f3a",
          model: "google/gemini-3.1-flash-image", status: "ready", balance: "$2.31 left", network: "https", enabled: true, checked: "Today 09:12" },
        { id: "home", name: "Home server", kind: "openai", base: "http://192.168.1.20:8188/v1", key: "", model: "flux.2-klein-4b",
          status: "offline", network: "lan", enabled: true, checked: "Yesterday 22:40" },
        { id: "phone", name: "This phone", kind: "local", status: "ineligible", network: "device", enabled: true },
      ],
      ref: { full: { date: "12 Mar 2026", hue: 24 }, face: { date: "12 Mar 2026", hue: 32 }, angle: null },
      collector: { endpoint: "", host: "", ok: false },
      index: { done: 48210, total: 48522 },
    };
  }

  const api = { PAGES, SETTINGS: S, BY, initialState, money };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.GalleryRegistry = api;
})(typeof window !== "undefined" ? window : globalThis);
