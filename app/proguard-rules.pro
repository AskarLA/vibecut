# VibeCut — правила R8 для релиза.
# Media3, Billing и AdMob приносят свои правила сами (consumer rules в их AAR).

# Номера строк в отчётах о падениях из Google Play (имена классов восстанавливает mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# WorkManager (его тянет AdMob) создаёт свою базу Room через отражение: класс *_Impl
# ищется по имени, и R8 без этого правила вырезает его — релиз падал при запуске
# («Failed to create an instance of androidx.work.impl.WorkDatabase»).
-keep class * extends androidx.room.RoomDatabase { <init>(); }
