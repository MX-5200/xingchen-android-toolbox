# Backdrop and Compose use their library consumer rules.
# Keep error messages and source locations useful in preview crash reports.
-keepattributes SourceFile,LineNumberTable

# PdfBox-Android's optional JPEG2000 codec is not bundled; ordinary PDF page work remains available.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder
