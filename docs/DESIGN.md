# SyncPipit design

**Character:** calm, precise, legible. A utility people trust with their files: status first, then controls. No stock
illustrations, gradients, glass or decoration that carries no information.

**Colour:** ink (`#14212B`) and apricot (`#FF8A50`) from the pipit's back and breast, on true white or deep ink. In light
theme filled buttons are ink and apricot marks activity (progress, selection). Green, amber and red mean success, needs
attention and failure only, and always come with a word or icon. Use `MaterialTheme.colorScheme` and
`MaterialTheme.status`; never hard-code a colour in a screen.

**Type:** Hanken Grotesk through `MaterialTheme.typography`. Live numbers use `TextStyle.tabular`. Sentence case
everywhere, no all-caps labels.

**Layout:** `PipitScreen` + `pipitItem()` + `Section` + `PipitRow`/`SwitchRow` from `ui/components/Kit.kt`. 16 dp gutter,
content capped at 720 dp, two panes from 840 dp. Works from 320 dp wide, at 200 % font size, in landscape and RTL.
Touch targets are at least 48 dp.

**Motion:** short and functional: 150-250 ms, only transform and alpha. Respect "remove animations".

**Words:** plain, specific, in the user's terms. "Device" and "remote", never "source/target". Say what happened and what
to do: "Sign-in expired. Reconnect to keep syncing." Buttons are verbs that match their result. Destructive actions say
exactly what is removed and where from, and whether it can be undone.

**States:** every screen handles loading, empty, error, offline and long content (80-character names, 100 000 files).
