# ML Kit looks up its components (SharedPrefManager etc.) through Firebase component registrars found by
# reflection. R8 optimisation broke that: GmsBarcodeScanning.getClient() threw an NPE (null SharedPrefManager)
# and the Scan QR button crashed the release build.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_code_scanner.** { *; }
-keep class com.google.firebase.components.** { *; }

# Navigation SDK instantiates its internal (package-private) classes by reflection. R8 moved them to other
# packages, which crashed the release build (IllegalAccessException in navigation.internal.alt) and broke its
# authorization handshake ("Authorization failure" with a valid key). The SDK is prebuilt anyway; leave it as is.
-keep class com.google.android.libraries.navigation.** { *; }
-keep class com.google.android.libraries.mapsplatform.** { *; }
-keep class com.google.android.gms.maps.** { *; }

# WorkManager (pulled in by Glance): Room instantiates the generated database by reflection
-keep class * extends androidx.room.RoomDatabase
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-dontwarn androidx.room.paging.**
