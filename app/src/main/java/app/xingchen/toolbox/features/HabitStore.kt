package app.xingchen.toolbox.features

import android.content.Context
import java.time.LocalDate

internal class HabitStore private constructor(context: Context) : TransactionalStateStore<HabitState>(
    context, "habits.db", ::HabitState, HabitCodec::decode, HabitCodec::encode
) {
    // Stable editor IDs make retrying a save safe even if rotation hid the original commit result.
    suspend fun save(id: String, name: String): HabitState = update { state ->
        if (state.habits.any { it.id == id }) HabitEngine.rename(state, id, name)
        else HabitEngine.add(state, id, name)
    }

    suspend fun setChecked(id: String, date: LocalDate, checked: Boolean): HabitState = update { state ->
        HabitEngine.setChecked(state, id, date, checked, LocalDate.now())
    }

    suspend fun delete(id: String): HabitState = update { state -> HabitEngine.delete(state, id) }

    companion object {
        @Volatile private var instance: HabitStore? = null

        fun get(context: Context): HabitStore = instance ?: synchronized(this) {
            instance ?: HabitStore(context.applicationContext).also { instance = it }
        }
    }
}
