package app.xingchen.toolbox.features

import android.content.Context
import java.time.LocalDate

internal class TimetableStore private constructor(context: Context) : TransactionalStateStore<TimetableState>(
    context, "timetable.db", ::TimetableState, TimetableCodec::decode, TimetableCodec::encode
) {
    suspend fun save(course: Course): TimetableState = update { TimetableEngine.saveCourse(it, course) }

    suspend fun delete(id: String): TimetableState = update { TimetableEngine.deleteCourse(it, id) }

    suspend fun setTermStart(date: LocalDate): TimetableState = update { TimetableEngine.setTermStart(it, date) }

    companion object {
        @Volatile private var instance: TimetableStore? = null

        fun get(context: Context): TimetableStore = instance ?: synchronized(this) {
            instance ?: TimetableStore(context.applicationContext).also { instance = it }
        }
    }
}
