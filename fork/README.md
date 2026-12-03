# VMDroid one-app build

This folder turns [Artemis](https://github.com/ClassicOldSong/moonlight-android) (a Moonlight fork by ClassicOldSong,
GPL-3.0) into a single app with the VMDroid companion built in.

- `build-fork.sh` clones Artemis at a tested commit, applies the changes and builds signed APKs per ABI.
- `apply.py` makes every change. Edits to Artemis' own files are few and marked `VMDROID-HOOK`: app id and name,
  minimum Android 8, VMDroid's manifest entries, and the server list no longer being a launcher icon. The VMDroid
  code (`client/`) is copied in unchanged and detects at runtime that it is running inside the streaming app.

License: the merged app is GPL-3.0, like Artemis. Anyone who distributes it must offer its full source, which is
Artemis at the pinned commit plus this repository.
