package net.bramw.kotlintopmp.ktop

import androidx.compose.ui.input.key.Key
import net.bramw.kotlintopmp.ktop.ui.UITaskContainer

enum class UserAction {
    Continue,
}

sealed class Event(val name: String) {
    sealed class SDS {
        data object Publish : Event("SDS.Publish")
        data class ValueChanged<T>(val value: T) : Event("SDS.ValueChanged")
    }

    sealed class User {
        data class KeyPressed(val key: Key) : Event("User.KeyPressed")
        data class Action(val action: UserAction) : Event("User.Action")
    }

    sealed class UITask {
        data class Add(val task: UITaskContainer) : Event("UITask.Add")
        data class Remove(val task: UITaskContainer) : Event("UITask.Remove")
    }

    data class ValueChanged<T : Any>(val taskId: TaskId, val value: Value<T>?) : Event("ValueChanged")
    data class DoStep<T : Any>(val newTask: Task<T>, val causedByStableValue: Boolean) : Event("DoStep")

    data object Stop : Event("Stop")
}
// Design decision: remove [pred] from the Pred class since the predicate can also be directly enforced within the [then] function by simply returning [null], which signifies there is no suitable new task. [pred] currently does this job, but it does not have to do that. This also simplifies onAction which can just take a lambda that is equivalent to the [then] function. Actually, the Pred class may not be necessary at all for this, since [then] as a single function can do the work.

typealias ContinuationPredicate<T, V> = (Value<T>?) -> V?

sealed class Continuation<T, V> {
    data class OnValue<T : Any, V>(val predicate: ContinuationPredicate<T, V>) : Continuation<T, V>()
    data class OnAction<T : Any, V>(val action: UserAction, val predicate: ContinuationPredicate<T, V>) :
        Continuation<T, V>()
}

fun <T : Any, V : Any> onValue(block: ContinuationPredicate<T, Task<V>>): Continuation.OnValue<T, Task<V>> {
    return Continuation.OnValue(block)
}

fun <T : Any, V : Any> ifStable(block: (T) -> Task<V>): Continuation.OnValue<T, Task<V>> {
    return onValue {
        return@onValue if (it.isStableValue()) {
            block(it.inner)
        } else {
            null
        }
    }
}

fun <T : Any, V : Any> ifUnstable(block: (T) -> Task<V>): Continuation.OnValue<T, Task<V>> {
    return onValue {
        return@onValue if (it.isUnstableValue()) {
            block(it.inner)
        } else {
            null
        }
    }
}

fun <T : Any, V : Any> ifNoValue(block: () -> Task<V>): Continuation.OnValue<T, Task<V>> {
    return onValue {
        return@onValue if (it.isNoValue()) {
            block()
        } else {
            null
        }
    }
}

fun <T : Any, V : Any> onAction(action: UserAction, block: ContinuationPredicate<T, Task<V>>): Continuation.OnAction<T, Task<V>> {
    return Continuation.OnAction(action, block)
}