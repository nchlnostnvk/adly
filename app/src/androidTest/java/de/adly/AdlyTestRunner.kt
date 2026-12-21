package de.adly

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.runner.AndroidJUnitRunner

class AdlyTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, name: String, context: Context): Application =
        super.newApplication(cl, TestApplication::class.java.name, context)
}

class TestApplication : AdlyApplication() {
    override val database by lazy {
        Room.inMemoryDatabaseBuilder(this, ProgressDatabase::class.java).build()
    }
}

fun testCourse(context: Context): Course {
    fun asset(path: String) = context.assets.open(path).bufferedReader().use { it.readText() }
    return readCourse(asset(COURSE_ASSET)).revised(asset(REVISION_ASSET))
}

fun testLesson(context: Context) = testCourse(context).firstMission()
