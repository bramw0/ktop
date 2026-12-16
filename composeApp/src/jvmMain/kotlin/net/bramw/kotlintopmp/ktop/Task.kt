package net.bramw.kotlintopmp.ktop

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.bramw.kotlintopmp.ktop.sds.ReadWriteShared
import net.bramw.kotlintopmp.ktop.ui.UIKind
import net.bramw.kotlintopmp.ktop.ui.createInstance
import kotlin.properties.Delegates
import kotlin.reflect.KType


typealias WorkFunction<T> = suspend Task<T>.() -> Unit

enum class TaskKind {
    PureConst, PureValue, PureExpr, Transform, And, Or, OrLeft, OrRight, Step, Watch, Get, Set, Update, Delay, Wrapper, Custom
}

typealias TaskId = Long

sealed class Option<out T>{
    data class Some<T>(val value: T) : Option<T>()
    object None : Option<Nothing>()
}

val <T> Option<T>.valueOrNull: T?
    get() = if (this is Option.Some) value else null


// What are the consequences of assigning an id to every running task, or every created task (that may never run at all)?
class Task<T : Any> internal constructor(
    var id: TaskId,
    var name: String,
    // To be able to traverse the task tree in order to find the UI tasks required to be displayed.
    var children: Set<Task<*>>,
    var initialValue: Value<T>? = null,
    var kind: TaskKind = TaskKind.Custom,
    var uiKind: UIKind? = null,
    var work: WorkFunction<T>
) {
    // ------- Below is all associated data used in the UI.
    // KType instance of T.
    lateinit var type: KType
    fun hasType(): Boolean = this::type.isInitialized

    // Force redraw of the task UI in compose.
    // Is only used if kind == Step and this value is immediately initialized upon the creation of a step combinator.
    lateinit var redraw: MutableState<Boolean>

    // Contains continuations: only present if this task is that of a step combinator. This is immediately initialized upon the creation of a step combinator.
    // The generic type parameters are not relevant since this property is only accessed in places where the generic type parameters would not be available.
    lateinit var continuationActionResults: SnapshotStateMap<UserAction, Task<*>?>
    fun hasContinuationActionResults(): Boolean = this::continuationActionResults.isInitialized

    // Contains the SDS which is written to in the updateInformation and enterInformation task.
    // Is immediately initialized upon the creation of an updateInformation or enterInformation task.
    lateinit var writeSDS: ReadWriteShared<T, T>
    fun hasWriteSDS(): Boolean = this::writeSDS.isInitialized

    // This proxy method is used to coerce the compiler into creating a value of the star projection type
    // when saving an updated value in updateInformation.
    fun createInstance(args: Map<Any?, Any?>?): Option<T> = type.createInstance(args) as Option<T>

    lateinit var runningTasksHandler: (Throwable?) -> Unit

    // Whether this task is part of a task composition.
    var inComposition = false

    var started: MutableState<Boolean> = mutableStateOf(false)
    // ------- Above is all associated data used in the UI.

    // Reference to Task lifecycle?
    lateinit var handle: Job

    val valueSubscribersMutex = Mutex()
    var valueSubscribers = mutableSetOf<Task<*>>()

    val channel: Channel<Event> = Channel(UNLIMITED)

    var value: Value<T>? by Delegates.vetoable(initialValue) { _, oldValue, newValue ->
        if (!oldValue.isStableValue() && oldValue != newValue) {
            runBlocking {
                valueSubscribersMutex.withLock {
                    valueSubscribers.forEach {
                        it.sendEvent(Event.ValueChanged(id, newValue))
                    }
                }
            }

            if (!inComposition && newValue.isStableValue()) {
                // we are the top-level task, and we have a stable value: send a stop down the task tree
                sendEvent(Event.Stop)
            }

            return@vetoable true
        } else {
            return@vetoable false
        }
    }

    suspend fun evaluate() {
        if (value.isStableValue()) return
        this@Task.work()
    }

    suspend fun removeSubscriber(t: Task<*>) {
        valueSubscribersMutex.withLock {
            valueSubscribers.remove(t)
        }
    }

    suspend fun subscribe(t: Task<*>, emitNoValue: Boolean = false) {
        valueSubscribersMutex.withLock {
            valueSubscribers.add(t)
        }

        if (emitNoValue || !value.isNoValue()) t.sendEvent(Event.ValueChanged(id, value))
    }

    fun sendEvent(event: Event) {
        val result = channel.trySend(event)
        if (result.isClosed) {
            println("Could not send event $event to task $id, reason: ${result.exceptionOrNull()}")
        } else {
            println("Sent event ${event.name}=$event to task $id")
        }
    }

    fun start(scope: CoroutineScope, relaunch: Boolean = false) {
        if (!this::handle.isInitialized || handle.isCompleted || relaunch) {
            if (this::handle.isInitialized && (handle.isCompleted || relaunch)) {
                // If we relaunch, reset to the initial task value
                this.value = initialValue
            }

            handle = scope.launch(CoroutineName("$id: $name"), start = CoroutineStart.LAZY) {
                this@Task.evaluate()
            }

            if (this::runningTasksHandler.isInitialized) {
                handle.invokeOnCompletion(runningTasksHandler)
            }
        }

        handle.start()
        started.value = true
    }
}

suspend fun <T : Any> Task<T>.handleStop(block: suspend Task<T>.() -> Unit) {
    block()
    println("task $id: cancelling channel")
    channel.cancel()
}
