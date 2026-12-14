# Keep gomobile-generated Go entry points (finderlib) reachable.
-keep class finderlib.** { *; }
-keep interface finderlib.** { *; }
-dontwarn finderlib.**
-dontwarn go.**
