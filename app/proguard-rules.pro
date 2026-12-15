# Room creates each database's generated *_Impl class by reflection. Glance's WorkManager pulls in
# Room 2.2.5, whose own rule keeps the class but not its constructor, so R8 full mode strips it and
# the app crashes at startup ("Failed to create an instance of androidx.work.impl.WorkDatabase").
-keep class * extends androidx.room.RoomDatabase { <init>(); }
