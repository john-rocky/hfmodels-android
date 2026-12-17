# tasks-audio 1.4.0 looks up these classes and static factories by name from JNI.
-keep class com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriber { native <methods>; }
-keep class com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult { public static *** create(...); }
-keep class com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult$Segment { public static *** create(...); }
-keep class com.google.mediapipe.tasks.audio.texttospeech.** { *; }
-keep class com.google.mediapipe.framework.MediaPipeException { <init>(...); }

# protobuf-javalite builds the schema from generated field names.
-keepclassmembers class com.google.mediapipe.** extends com.google.protobuf.GeneratedMessageLite { <fields>; }
