Place the public launcher modpack archive here as `mods.zip`.

This API endpoint (`/mods/mods.zip`) is kept for compatibility only : the PC
launcher and the Android APK now download `mods.zip` from a Dropbox share link
(`NEXORARP_MODS_URL` on PC, `DROPBOX_MODS_URL` in `NexoraMods.java` on Android).

The archive should contain `.jar` files at its root, or inside one top-level
`mods/` directory.
