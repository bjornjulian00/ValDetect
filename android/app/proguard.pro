# Leaves out what is not used, but keeps every name, so that anyone can check what is in the app
-dontobfuscate

# Nothing writes to the phone's log, libraries included
-assumenosideeffects class android.util.Log { public static int *(...); }
-assumenosideeffects class java.io.PrintStream { public void print*(...); }
