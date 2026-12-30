# kotlinx.serialization: its own rules are bundled with the library; keep our serializable models readable in logs.
-keepattributes SourceFile,LineNumberTable,*Annotation*,InnerClasses
-renamesourcefileattribute SourceFile
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
