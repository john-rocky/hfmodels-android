# WorkManager (the SDK's downloads) opens its Room database by the generated class's name: R8 must keep that
# class and its no-argument constructor, or the app stops at start with "Failed to create an instance of class
# androidx.work.impl.WorkDatabase" (release build, 2026-12-08, Pixel 8a).
-keep class * extends androidx.room.RoomDatabase { <init>(); }
