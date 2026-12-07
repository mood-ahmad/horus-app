# ProGuard/R8 rules for the Horus release build.
#
# The first minified release is not the place to find out that a setting was stored under a name
# R8 renamed. Everything below is either the stored format or something that is looked up by name at
# run time; the reasoning is written next to each rule so the next person does not delete one.

# ---------------------------------------------------------------------------------------------
# The stored format
# ---------------------------------------------------------------------------------------------
# Settings live in DataStore as JSON and are read back by field name through Gson. A renamed field
# is not a compile error: Gson finds no field for the stored key, the value silently falls back to
# its default, and the user sees their configuration reset after an update. So the whole models
# package keeps its names, and so does every enum constant, because enum values are stored as their
# names too.
-keep class neth.iecal.curbox.data.models.** { *; }
-keepclassmembers enum ** { *; }
-keepclassmembers class * { @com.google.gson.annotations.SerializedName <fields>; }

# Gson reads the generic type of a field through the Signature attribute and its annotations, and
# it looks the type up through TypeToken. Strip either and deserialization of a nested setting fails.
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# ---------------------------------------------------------------------------------------------
# Things the app looks up by name
# ---------------------------------------------------------------------------------------------
# Room resolves its generated implementation from the database class, and entities are read through
# generated code that names every column.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# Anything handed across a Binder boundary is a Parcelable, and Android instantiates it through the
# static CREATOR field.
-keepclassmembers class * implements android.os.Parcelable { static ** CREATOR; }

# The API contract and its AIDL stub are called by other apps; the command and status strings are
# the public surface.
-keep class neth.iecal.curbox.api.** { *; }
-keep interface neth.iecal.curbox.api.** { *; }

# The version and the relay identity are read back out of the built artifact by the release gate and
# by the device report, so the class that holds them stays as it is.
-keep class neth.iecal.curbox.BuildConfig { *; }

# ---------------------------------------------------------------------------------------------
# Readable reports
# ---------------------------------------------------------------------------------------------
# This app is GPL-3 and its diagnostics are meant to be read: a device report quotes class and method
# names, and an obfuscated stack trace is a report nobody can act on. Nothing is renamed; what is
# unused is still removed, which is where the size comes from.
-keepnames class neth.iecal.curbox.** { *; }

# ---------------------------------------------------------------------------------------------
# Warnings that are not errors here
# ---------------------------------------------------------------------------------------------
# OkHttp references these optional TLS providers; none of them is on the classpath.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
