# Room creates each database's generated *_Impl class by reflection. Glance's WorkManager pulls in
# Room 2.2.5, whose own rule keeps the class but not its constructor, so R8 full mode strips it and
# the app crashes at startup ("Failed to create an instance of androidx.work.impl.WorkDatabase").
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# Same problem in that WorkManager (2.7.1, via Glance): it creates input mergers by reflection and its
# rule keeps only the class, so R8 strips the constructor and every widget update fails ("has no zero
# argument constructor"), leaving the widgets spinning.
-keep class * extends androidx.work.InputMerger { <init>(); }

# WorkManager creates workers by reflection from their class name. Its own rule should keep the
# constructor, but after the two problems above, keep it explicitly for the wait alert worker too.
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
