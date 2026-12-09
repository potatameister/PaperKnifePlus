# Optimization settings
-optimizationpasses 5
-allowaccessmodification
# -mergeinterfacesaggressively intentionally omitted: it can break
# libraries that rely on interface identity (e.g. PDFBox/reflection).
# R8 full mode already performs aggressive member/class merging.

# Attributes needed by reflection-based libraries (Coil, PDFBox).
-keepattributes Signature,InnerClasses,EnclosingMethod

# PDFBox-Android R8/ProGuard Rules (Refined)
# Only keep necessary components for font loading and reflection
-keep class com.tom_roush.pdfbox.pdmodel.font.PDFont { *; }
-keep class com.tom_roush.pdfbox.pdmodel.font.PDType0Font { *; }
-keep class com.tom_roush.pdfbox.pdmodel.font.PDType1Font { *; }
-keep class com.tom_roush.pdfbox.pdmodel.font.PDTrueTypeFont { *; }
-keep class com.tom_roush.pdfbox.pdmodel.font.PDCIDFontType2 { *; }
-keep class com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont { *; }
-keep class com.tom_roush.pdfbox.pdmodel.font.PDType3Font { *; }

# Allow stripping of unused filters and components
-dontwarn com.tom_roush.pdfbox.filter.JPXFilter
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-dontwarn javax.xml.stream.**

# Compose and Material3 rules are automatically included in the libraries.
# Generic keep rules here are redundant and prevent optimization.
# (Removed)

# Coil 2.6.0 ships no consumer rules; the app wires ImageLoader explicitly
# and the library uses no runtime reflection, so keep only the public
# singleton entry point instead of the whole package.
-keep class coil.Coil { *; }
-dontwarn coil.**
