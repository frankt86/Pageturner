# JEBML uses reflection
-keepclassmembers class * extends org.ebml.Element {
    <init>(...);
}

# Glance finds the widgets to update by the class name of their GlanceAppWidget. If R8 merges
# NowPlayingWidget and ShelfWidget into one class, updating one turns the other into it.
-keep class * extends androidx.glance.appwidget.GlanceAppWidget

# Readium uses a few helpers of Koi, whose other parts need the old support library
-dontwarn android.support.**

# ML Kit creates its registrars by their name in the manifest. Its own rules only keep the classes,
# and without a constructor every client of ML Kit fails with a NullPointerException.
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
