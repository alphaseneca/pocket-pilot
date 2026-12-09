package com.ideastick.idea_stick

import io.flutter.embedding.android.FlutterActivity

// Uses the engine created by IdeaStickApplication, so closing the screen does
// not stop the Dart code that talks to the stick.
class MainActivity : FlutterActivity() {
    override fun getCachedEngineId(): String = IdeaStickApplication.ENGINE_ID
    override fun shouldDestroyEngineWithHost(): Boolean = false
}
