# Trypt Mania's StepMania art

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on Trypt Mania's noteskins, theme art or imports.

## Trypt Mania's StepMania art

The retro noteskin (`assets/stepmania/skins/retro`) and the default theme's
judgement, grade and full-combo art with its typefaces
(`assets/stepmania/theme`) are cut from a StepMania checkout by
`tools/stepmania_skin/build_retro_skin.py` and `build_theme.py`. Regenerate
them with those scripts rather than editing the PNGs; each writes the licence
StepMania's notice requires next to the art.

Noteskins, themes and announcers the listener imports from StepMania
downloads are not shipped art: they are baked on the phone at import
(`glyph/style/`), each with a `LICENSE.txt` naming where it came from, and
never added to the repository.
