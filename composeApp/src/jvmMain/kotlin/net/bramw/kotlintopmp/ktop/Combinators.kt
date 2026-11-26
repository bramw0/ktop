package net.bramw.kotlintopmp.ktop

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import net.bramw.kotlintopmp.ktop.Event.*
import net.bramw.kotlintopmp.ktop.sds.ReadWriteShared
import net.bramw.kotlintopmp.ktop.sds.watch
import net.bramw.kotlintopmp.ktop.sds.withShared
import net.bramw.kotlintopmp.ktop.ui.UIKind
import kotlin.reflect.typeOf
import kotlin.time.Duration


fun <T : Any> TaskScope.pure(v: T): Task<T> = createTask(initialValue = stableValue(v), kind = TaskKind.PureConst) {}
fun <T : Any> TaskScope.pure(v: Value<T>?): Task<T> = createTask(initialValue = v, kind = TaskKind.PureValue) {}
fun <T : Any> TaskScope.pure(f: () -> T): Task<T> =
    createTask(initialValue = stableValue(f()), kind = TaskKind.PureExpr) {}

fun TaskScope.wait(duration: Duration): Task<Unit> = createTask(kind = TaskKind.Delay) { delay(duration); this.value = stableValue(Unit) }

fun <T : Any> TaskScope.repeatForever(block: () -> Task<T>): Task<T> = block() step ifStable { repeatForever(block) }
fun <T : Any> TaskScope.repeat(times: Int, block: (i: Int) -> Task<T>): Task<T> = if (times > 1) {
    block(times - 1) step ifStable { repeat(times - 1, block) }
} else {
    block(times - 1)
}

context(ts: TaskScope)
infix fun <T : Any, V : Any> Task<T>.trans(f: (T) -> V): Task<V> = this transValue {
    it.value?.let { tmp ->
        Value(f(tmp.inner), tmp.stability)
    }
}

// TODO: DONE - Check in TopHat and iTasks whether stability of resulting trans task should always be the same as the receiver task (that it transforms)
// yes! keep stability
context(ts: TaskScope)
infix fun <T : Any, V : Any> Task<T>.transValue(f: (ValueChanged<T>) -> Value<V>?): Task<V> = with(ts) {
    return createTask(kind = TaskKind.Transform, children = setOf(this@transValue)) {
        val lhs = this@transValue
        lhs.subscribe(this)
        lhs.start(scope)

        for (event in this.channel) {
            when (event) {
                is Stop -> handleStop {
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(event)
                }

                is ValueChanged<*> -> {
                    this.value = f(event as ValueChanged<T>)
                }

                else -> {
                    lhs.sendEvent(event)
                }
            }

            yield()
        }
    }
}

context(ts: TaskScope)
infix fun <T : Any> Task<*>.orRight(other: Task<T>): Task<T> = with(ts) {
    return createTask(kind = TaskKind.OrRight, children = setOf(this@orRight, other)) {
        val lhs = this@orRight

        lhs.subscribe(this)
        lhs.start(scope)

        other.subscribe(this)
        other.start(scope)

        for (event in this.channel) {
            when (event) {
                is Stop -> handleStop {
                    // Remove our references and propagate the Stop event. Then break the loop
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(event)

                    other.removeSubscriber(this)
                    other.sendEvent(event)
                }

                is ValueChanged<*> -> {
                    if (event.taskId == other.id) {
                        this.value = event.value as Value<T>?
                    } else {
                        // Not an event we want, tunnel it just in case
                        lhs.sendEvent(event)
                        other.sendEvent(event)
                    }
                }

                else -> {
                    // Tunnel events to the child tasks.
                    lhs.sendEvent(event)
                    other.sendEvent(event)
                }
            }

            yield()
        }
    }
}

context(ts: TaskScope)
infix fun <T : Any> Task<T>.orLeft(other: Task<*>): Task<T> = with(ts) {
    return createTask(kind = TaskKind.OrLeft, children = setOf(this@orLeft, other)) {
        val lhs = this@orLeft

        lhs.subscribe(this)
        lhs.start(scope)

        other.subscribe(this)
        other.start(scope)

        for (event in this.channel) {
            when (event) {
                is Stop -> handleStop {
                    // Remove our references and propagate the Stop event. Then break the loop
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(event)

                    other.removeSubscriber(this)
                    other.sendEvent(event)
                }

                is ValueChanged<*> -> {
                    if (event.taskId == lhs.id) {
                        this.value = event.value as Value<T>?
                    } else {
                        // Not an event we want, tunnel it just in case
                        lhs.sendEvent(event)
                        other.sendEvent(event)
                    }
                }

                else -> {
                    // Tunnel events to the child tasks.
                    lhs.sendEvent(event)
                    other.sendEvent(event)
                }
            }

            yield()
        }
    }

}

context(ts: TaskScope)
// TODO: refactor this to use a general `parallel` combinator and adhere to the iTasks implementation and the draft?
infix fun <T : Any> Task<T>.or(other: Task<T>): Task<T> = with(ts) {
    return createTask(kind = TaskKind.Or, children = setOf(this@or, other)) {
        val lhs = this@or

        lhs.subscribe(this)
        lhs.start(scope)

        other.subscribe(this)
        other.start(scope)

        var lastValueIsLhs = false
        var lhsIsNoValue = false
        var rhsIsNoValue = false

        for (event in this.channel) {
            when (event) {
                is Stop -> handleStop {
                    // Remove our references and propagate the Stop event. Then break the loop
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(event)

                    other.removeSubscriber(this)
                    other.sendEvent(event)
                }

                is ValueChanged<*> -> {
                    if (event.taskId == lhs.id) {
                        if (event.value.isNoValue()) {
                            if (!lastValueIsLhs) {
                                lhsIsNoValue = true
                            } else if (rhsIsNoValue) {
                                this.value = null
                            }
                        } else {
                            this.value = event.value as Value<T>?
                            lastValueIsLhs = true
                        }
                    } else if (event.taskId == other.id) {
                        if (event.value.isNoValue()) {
                            if (lastValueIsLhs) {
                                rhsIsNoValue = true
                            } else if (lhsIsNoValue) {
                                this.value = null
                            }
                        } else {
                            this.value = event.value as Value<T>?
                            lastValueIsLhs = false
                        }
                    } else {
                        // Not an event we want, tunnel it just in case
                        lhs.sendEvent(event)
                        other.sendEvent(event)
                    }
                }

                else -> {
                    // Tunnel events to the child tasks.
                    lhs.sendEvent(event)
                    other.sendEvent(event)
                }
            }

            yield()
        }
    }

}

context(ts: TaskScope)
// TODO: refactor this to use a general `parallel` combinator and adhere to the iTasks implementation and the draft?
infix fun <T : Any, V : Any> Task<T>.and(other: Task<V>): Task<Pair<T, V>> = with(ts) {
    return createTask(kind = TaskKind.And, children = setOf(this@and, other)) {
        val lhs = this@and

        lhs.subscribe(this)
        lhs.start(scope)

        other.subscribe(this)
        other.start(scope)

        var lastValue: Any? = null
        var lastValueIsLhs = false
        var isRhsStable = false
        var isLhsStable = false

        for (event in this.channel) {
            when (event) {
                is Stop -> handleStop {
                    // Remove our references and propagate the Stop event. Then break the loop
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(event)

                    other.removeSubscriber(this)
                    other.sendEvent(event)
                }

                is ValueChanged<*> -> {
                    if (event.taskId == lhs.id) {
                        if (event.value.hasValue()) {
                            // We received a value from the lhs task
                            isLhsStable = event.value.isStableValue()
                            if (lastValue != null) {
                                // We remembered a value.
                                // If its from the rhs, it is stable, and we are stable, set stable value.
                                // Else if our last value is already from lhs, update it; we do not have a rhs value present in that case.
                                // Else our last value must be from rhs and either the received lhs value or the remembered rhs value is not stable, so we set an unstable value.
                                if (!lastValueIsLhs && isLhsStable && isRhsStable) {
                                    this.value = stableValue(Pair(event.value.inner as T, lastValue as V))
                                } else if (lastValueIsLhs) {
                                    lastValue = event.value.inner
                                } else {
                                    this.value = unstableValue(Pair(event.value.inner as T, lastValue as V))
                                }
                            } else {
                                // No last value present, set it
                                lastValue = event.value.inner
                                lastValueIsLhs = true
                            }
                        } else {
                            // We received a no value from the lhs task
                            // Remember the current rhs value if it exists, isRhsStable should still contain this value's stability.
                            // Set value to no value.
                            this.value?.inner?.second.let {
                                lastValue = it
                                lastValueIsLhs = false
                            }
                            this.value = null
                        }
                    } else if (event.taskId == other.id) {
                        if (event.value.hasValue()) {
                            isRhsStable = event.value.isStableValue()
                            if (lastValue != null) {
                                if (lastValueIsLhs && isRhsStable && isLhsStable) {
                                    this.value = stableValue(Pair(lastValue as T, event.value.inner as V))
                                } else if (!lastValueIsLhs) {
                                    lastValue = event.value.inner
                                } else {
                                    this.value = unstableValue(Pair(lastValue as T, event.value.inner as V))
                                }
                            } else {
                                lastValue = event.value.inner
                                lastValueIsLhs = false
                            }
                        } else {
                            // Remember lhs
                            this.value?.inner?.first.let {
                                lastValue = it
                                lastValueIsLhs = true
                            }
                            this.value = null
                        }
                    } else {
                        // Not an event we want, tunnel it just in case
                        lhs.sendEvent(event)
                        other.sendEvent(event)
                    }
                }

                else -> {
                    // Tunnel events to the child tasks.
                    lhs.sendEvent(event)
                    other.sendEvent(event)
                }
            }

            yield()
        }
    }

}

context(ts: TaskScope)
infix fun <T : Any, V : Any> Task<T>.step(rhs: Continuation<T, Task<V>>): Task<V> = this step listOf(rhs)

context(ts: TaskScope)
infix fun <T : Any, V : Any> Task<T>.step(rhs: Collection<Continuation<T, Task<V>>>): Task<V> = with(ts) {
    return createTask(kind = TaskKind.Step, children = setOf(this@step)) {
        val lhs = this@step
        lhs.subscribe(this)
        lhs.start(scope)

        for (event in this.channel) {
            when (event) {
                is DoStep<*> -> {
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(Stop)

                    val newTask = event.newTask as Task<V>
                    this.id = newTask.id
                    this.name = "${this.name} -> ${newTask.name}"
                    this.children = newTask.children
                    this.initialValue = newTask.initialValue
                    this.work = newTask.work
                    // copy the type in case the new task is a UI task with its type set.
                    if (newTask.hasType()) {
                        this.type = newTask.type
                    }
                    if (newTask.hasContinuationActionResults()) {
                        this.continuationActionResults = newTask.continuationActionResults
                    }
                    if (newTask.hasWriteSDS()) {
                        this.writeSDS = newTask.writeSDS
                    }
                    // Do not copy the value subscribers. The value subscribers of this step task subscribed knowing that this step task would produce a task of type V; which happens when it steps. The new task will not have any value subscribers, since it is the top task of that task tree.
                    // It is therefore also not needed to copy the inComposition value, since the new task will always have it set to false, and the inComposition value is always set by a parent task.


                    this.kind = newTask.kind
                    this.uiKind = newTask.uiKind // inherit the UI kind if the new task is a UI task

                    // Force a recomposition of this UI
                    this.redraw.value = !this.redraw.value

                    // This will only replace the current coroutine running the work function, which is a property of the current Task object; the channel of the current Task object will be reused as that of the rhs continuation.
                    this.start(scope, relaunch = true)

                    // TODO: how to empty current channel? Should we empty the current channel?
//                        channel.receiveAsFlow().collect {}
                    break // Break out of current for loop, ending the execution of `this.work`, while keeping the channel intact to be reused by the new instance of `this.work`, which has just been set to `newTask.work`.
                }

                is Stop -> handleStop {
                    lhs.removeSubscriber(this)
                    lhs.sendEvent(event)
                }

                is ValueChanged<*> -> run lambda@{
                    val value = event.value as Value<T>?

                    for (cont in rhs) {
                        if (cont is Continuation.OnValue<T, Task<V>>) {
                            cont.predicate(value)?.let { newTask ->
                                println("task $id: step continuing to task ${newTask.id}")
                                // TODO: what happens if a new Value event was sent before DoStep? Should we use Priority channels?
                                this.sendEvent(DoStep(newTask, event.value.isStableValue()))
                                return@lambda
                            }
                        } else if (cont is Continuation.OnAction<T, Task<V>>) {
                            continuationActionResults[cont.action] = cont.predicate(value)
                        }
                    }
                }

                is User.Action -> {
                    for (cont in rhs) {
                        if (cont is Continuation.OnAction<T, Task<V>> && cont.action == event.action) {
                            // All the continuation results were already computed when the last value was received to show button availability in the UI; reuse these results.
                            continuationActionResults[cont.action]?.let { newTask ->
                                println("task $id: step continuing to task ${newTask.id} with action ${cont.action}")
                                this.sendEvent(DoStep(newTask, false))
                                break
                            }
                        }
                    }
                }

                else -> {
                    lhs.sendEvent(event)
                }
            }

            yield()
        }
    }.apply {
        redraw = mutableStateOf(false)
        continuationActionResults = mutableStateMapOf()

        rhs.forEach {
            // How to encode in a predicate whether it will always return true? Perhaps try and execute the continuation already with a null value? Since that is the initial value of a step task...
            // This is needed to be able to show the correct availability for that action on the first render before the task has started.
            // But first try it without the above question; test whether it is actually needed.
            // Then, think about how the step will work with regard to the running tasks.

            // Setting this to the result of the predicate if it were given null would result in different behavior than iTasks. The continue button of a top-level step with a nested step that also has a continue button, will be clickable even though it should remain disabled until all its child steps have continued.
            // Therefore, all continuationActionResults will remain disabled until a new value has been obtained from its child lhs to recreate the same behavior as iTasks.
            if (it is Continuation.OnAction<T, Task<V>>) {
                continuationActionResults[it.action] = null
            }
        }
    }
}

context(ts: TaskScope)
infix fun <T : Any, V : Any> Task<T>.seq(other: (T) -> Task<V>): Task<V> = with(ts) {
    return (this@seq step ifStable(other))
}

context(ts: TaskScope)
infix fun <T : Any, V : Any> Task<T>.seqNoShare(other: Task<V>): Task<V> = with(ts) {
    return (this@seqNoShare seq { other })
}

inline fun <reified T : Any> TaskScope.updateInformation(value: T): Task<T> {
    return withShared(value) {
        updateSharedInformation<T>(it)
    }
}

inline fun <reified T : Any> TaskScope.updateSharedInformation(sds: ReadWriteShared<T, T>): Task<T> {
    return watch(sds).apply {
        // Set the uiTask variable so this ui task can be found when traversing through task children to find the correct task to display.
        uiKind = UIKind.Update
        type = typeOf<T>()
        writeSDS = sds
    }
}

inline fun <reified T : Any> TaskScope.viewInformation(value: T): Task<T> {
    return withShared(value) {
        viewSharedInformation<T>(it)
    }
}

// TODO: DONE - somehow change this such that the running task is only sent when the task is actually started, but such that it also contains the correct task in its signature (circular dependency?)
inline fun <reified R : Any> TaskScope.viewSharedInformation(sds: ReadWriteShared<R, *>): Task<R> {
    return watch(sds).apply {
        // Set the uiTask variable so this ui task can be found when traversing through task children to find the correct task to display.
        uiKind = UIKind.View
        type = typeOf<R>()
    }
}
