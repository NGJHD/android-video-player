# FFmpeg's native code looks up these classes and methods by name.
-keep class io.github.anilbeesetti.nextlib.media3ext.ffdecoder.Ffmpeg* { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
# Readable crash logs.
-keepattributes SourceFile,LineNumberTable
