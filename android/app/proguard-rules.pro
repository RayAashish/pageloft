# PageLoft R8 / ProGuard Rules

# Preserve Room entities, DAOs, Database, and migrations
-keep class com.readmaster.app.data.model.** { *; }
-keep class com.readmaster.app.data.db.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# Preserve engine models, converters, export, storage, and Google Drive sync
-keep class com.readmaster.app.engine.** { *; }
-keep class com.readmaster.app.data.dictionary.** { *; }
-keep class com.readmaster.app.data.translation.** { *; }
-keep class com.readmaster.app.data.storage.** { *; }
-keep class com.readmaster.app.data.converter.** { *; }
-keep class com.readmaster.app.data.sync.** { *; }

# KotlinX Serialization & Coroutines
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <methods>;
}

# Google Credential Manager, Play Services Auth & ML Kit
-keep class com.google.mlkit.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
