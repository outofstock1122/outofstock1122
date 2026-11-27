# kotlinx.serialization (backup format, AI schemas)
-keepattributes *Annotation*, InnerClasses, Signature
-keepclassmembers class **$$serializer { *; }
-keep,includedescriptorclasses class am.myfinance.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class am.myfinance.** { *** Companion; *; }
-dontnote kotlinx.serialization.**
# Room entities are referenced reflectively by TransactionWriter.diff for the audit log
-keepclassmembers class am.myfinance.data.db.TransactionEntity { <fields>; }
# ML Kit GenAI
-dontwarn com.google.mlkit.genai.**
-dontwarn com.google.errorprone.annotations.**
