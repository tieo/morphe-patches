# Reverse-engineering notes

Obfuscated identifiers found while working on a patch, kept as real names instead of
being rediscovered from scratch every time a fingerprint breaks.

## Layout

`<app package or short name>/<app version>.tiny` — one file per app version, in
[Tiny v2](https://wiki.fabricmc.net/documentation:tiny2) format. A mapping is only
good for the exact version it was made against: an app update reshuffles which
obfuscated name means what, so there is no attempt to carry a mapping forward.

## Writing one

Tab-separated, one class per block, its methods/fields indented one tab under it:

```
tiny	2	0	official	named
c	androidx/appcompat/widget/b0	ebk/ui/preferences/settings/SettingsStateComputer
	m	(Lebk/...;Lkotlin/...;)Ljava/lang/Object;	y	shouldShowAdFreeRow
```

The JVM descriptor (`(Largs;)Lreturn;`) for a method, or the type descriptor for a
field, is required and must match exactly — read it out of the app's own smali
(`apktool d app.apk`) or a dexdump listing, not out of a decompiled Java signature,
which can be ambiguous about arrays/generics.

## Using one

```sh
jadx --mappings-path reverse-engineering/kleinanzeigen/2026.35.0.tiny \
     --mappings-mode read \
     -d out app.apk
```

Every reference to a mapped identifier comes out under its real name throughout the
whole decompile, not just at its declaration. `--mappings-mode read` only reads the
file; it never writes to it; add lines by hand as more of the app is understood.
