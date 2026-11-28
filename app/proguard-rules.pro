# ML Kit (the barcode scanner) creates these by the names listed in the manifest; without the rule R8 removes them
# and the scanner crashes with a NullPointerException when it is first used.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
