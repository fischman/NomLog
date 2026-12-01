package org.fischman.nomlog.uitest

import android.os.Build
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

/** AndroidJUnitRunner that refuses to run anywhere but on an emulator, so that no test touches a phone's data. */
class EmulatorRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        // The emulator's virtual hardware: ranchu (goldfish on old system images).
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Tests run only on an emulator, not on ${Build.MODEL}" }
        super.onCreate(arguments)
    }
}
