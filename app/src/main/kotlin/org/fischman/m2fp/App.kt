package org.fischman.m2fp

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.DayOfWeek
import java.time.LocalDate

class App : Application() {
    lateinit var userDb: UserDb
    lateinit var foodDb: FoodDb
    lateinit var health: HealthSync

    /** Bumped on every user-data change; screens read it so that they re-query. */
    val dataVersion = mutableIntStateOf(0)

    /** The day the diary shows. */
    var day: LocalDate by mutableStateOf(LocalDate.now())

    /** Health Connect sync status line. */
    var syncState: String by mutableStateOf("")

    override fun onCreate() {
        super.onCreate()
        userDb = UserDb(this)
        foodDb = FoodDb(this)
        health = HealthSync(this)
    }

    fun changed() {
        dataVersion.intValue++
    }

    var weekEndDay: DayOfWeek
        get() = userDb.setting("week_end_day")?.toIntOrNull()?.let { DayOfWeek.of(it) } ?: DayOfWeek.SUNDAY
        set(v) {
            userDb.setSetting("week_end_day", v.value.toString())
            changed()
        }

    /** Burned calories counted for [e]: the reported figure times the user's multiplier. */
    fun burned(e: Exercise, rules: List<Multiplier> = userDb.multipliers()) = e.kcal * multiplierFor(e, rules)
}
