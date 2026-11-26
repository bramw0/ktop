package net.bramw.kotlintopmp.ktop.sds

import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import net.bramw.kotlintopmp.ktop.*
import kotlin.time.Clock

context(ts: TaskScope)
private suspend fun <R, OR> composedRead(lhs: ReadWriteShared<R, *>, rhs: ReadWriteShared<OR, *>): Pair<R, OR> {
    return lhs.lock.withLock {
        rhs.lock.withLock {
            val thisReader = ts.scope.async(CoroutineName("lhs composed reader")) {
                lhs.read()
            }

            val otherReader = ts.scope.async(CoroutineName("rhs composed reader")) {
                rhs.read()
            }

            val thisValue = thisReader.await()
//            println("lhs: read $thisValue")
            val otherValue = otherReader.await()
//            println("rhs: read $thisValue")
            Pair(thisValue, otherValue)
        }
    }
}

// TODO: should we launch this on the task scope or use a separate coroutinescope for non-task coroutines?
context(ts: TaskScope)
private suspend fun <W, OW> composedWrite(
    lhs: ReadWriteShared<*, W>, rhs: ReadWriteShared<*, OW>, newValue: Pair<W, OW>
) {
    lhs.lock.withLock {
        rhs.lock.withLock {
//            println("lhs: writing ${newValue.first}")
            val thisWriter = ts.scope.launch(CoroutineName("lhs composed writer")) {
                lhs.writeWithMessage(newValue.first)
            }

//            println("rhs: writing ${newValue.second}")
            val otherWriter = ts.scope.launch(CoroutineName("rhs composed writer")) {
                rhs.writeWithMessage(newValue.second)
            }

            thisWriter.join()
            otherWriter.join()
        }
    }
}

private suspend fun <R, W, T> projectedRead(rws: ReadWriteShared<R, W>, f: (R) -> T): T {
    return rws.lock.withLock {
        val v = rws.read()
        f(v)
    }
}

private suspend fun <R, W> defaultRead(rws: ReadWriteShared<R, W>): R {
    return rws.lock.withLock {
        rws.read()
    }
}

private suspend fun <R, W, T> projectedWrite(
    rws: ReadWriteShared<R, W>, newValue: T, f: (T, R?) -> W?, hasPreviousValue: Boolean = true
) {
    rws.lock.withLock {
        val v = if (hasPreviousValue) rws.read() else null

        f(newValue, v)?.let {
            rws.writeWithMessage(it)
        }
    }
}

private suspend fun <R, W> defaultWrite(rws: ReadWriteShared<R, W>, newValue: W) {
    rws.lock.withLock {
        rws.writeWithMessage(newValue)
    }
}

abstract class ReadWriteShared<R, W> {
    val lock: Mutex = Mutex(false)
    val valueSubscribers = mutableSetOf<Task<*>>()
    val valueSubscribersMutex = Mutex(false)

    abstract suspend fun write(newValue: W)

    abstract suspend fun read(): R

    open suspend fun writeWithMessage(newValue: W) {
        write(newValue)
        valueSubscribersMutex.withLock {
            valueSubscribers.forEach { it.sendEvent(Event.SDS.Publish) }
        }
    }

    open suspend fun readAsMessage(task: Task<*>) {
        val value = read()
        task.sendEvent(Event.SDS.ValueChanged(value))
    }

    internal suspend fun subscribe(task: Task<*>) {
        valueSubscribersMutex.withLock {
            valueSubscribers.add(task)
        }

        readAsMessage(task)
    }

    internal suspend fun removeSubscriber(task: Task<*>) {
        valueSubscribersMutex.withLock {
            valueSubscribers.remove(task)
        }
    }

    open fun <T> withRead(f: (R) -> T): ReadWriteShared<T, W> {
        return object : ReadWriteShared<T, W>() {
            override suspend fun read(): T = projectedRead(this@ReadWriteShared, f)

            override suspend fun write(newValue: W) = defaultWrite(this@ReadWriteShared, newValue)
        }
    }

    open fun <T> withWrite(f: (newValue: T, oldValue: R?) -> W?): ReadWriteShared<R, T> {
        return object : ReadWriteShared<R, T>() {
            override suspend fun read(): R = defaultRead(this@ReadWriteShared)

            override suspend fun write(newValue: T) = projectedWrite<R, W, T>(this@ReadWriteShared, newValue, f)
        }
    }

    context(ts: TaskScope)
    infix fun <OR, OW> compose(other: ReadWriteShared<OR, OW>): ReadWriteShared<Pair<R, OR>, Pair<W, OW>> {
        return object : ReadWriteShared<Pair<R, OR>, Pair<W, OW>>() {
            override suspend fun read(): Pair<R, OR> = composedRead(this@ReadWriteShared, other)

            override suspend fun write(newValue: Pair<W, OW>) = composedWrite(this@ReadWriteShared, other, newValue)
        }
    }


    fun toReadOnly(): ReadOnlyShared<R> {
        return object : ReadOnlyShared<R>() {
            override suspend fun read(): R = defaultRead(this@ReadWriteShared)
        }
        // Will not work since we cannot downcast from ReadWriteShared<R, Unit> to ReadOnlyShared<R>.
//        return withWrite<Unit> { _, _ -> null } as ReadOnlyShared<R>
    }

    fun toWriteOnly(): WriteOnlyShared<W> {
        return object : WriteOnlyShared<W>() {
            override suspend fun write(newValue: W) = defaultWrite(this@ReadWriteShared, newValue)
        }
    }
}

// Similar to type synonym in Clean, but does not allow the passing of default parameters or overriding of functions.
//typealias ReadOnlyShared<R> = ReadWriteShared<R, Unit>

abstract class ReadOnlyShared<R> : ReadWriteShared<R, Nothing>() {
    override suspend fun write(newValue: Nothing): Nothing = error("Trying to call write() to read-only share")
    override fun <T> withWrite(f: (newValue: T, oldValue: R?) -> Nothing?): Nothing =
        error("Trying to call withWrite() to read-only share")

    override suspend fun writeWithMessage(newValue: Nothing) =
        error("Trying to call writeWithMessage() on read-only share")

    override fun <T> withRead(f: (R) -> T): ReadOnlyShared<T> {
        return object : ReadOnlyShared<T>() {
            override suspend fun read(): T = projectedRead(this@ReadOnlyShared, f)
        }
    }

    context(ts: TaskScope)
    infix fun <OR> compose(other: ReadOnlyShared<OR>): ReadOnlyShared<Pair<R, OR>> {
        return object : ReadOnlyShared<Pair<R, OR>>() {
            override suspend fun read(): Pair<R, OR> = composedRead(this@ReadOnlyShared, other)
        }
    }
}

// TODO: DONE - Should you be able to compose a ReadOnlyShared and ReadWriteShared together? Should you be able to write to the combined SDS, but only give one of the two values since the other does not support writing?
// Yes! Since ReadOnlyShared<R> == ReadWriteShared<R, Nothing> this should just work and should not be treated as different types.

abstract class WriteOnlyShared<W> : ReadWriteShared<Nothing, W>() {
    override suspend fun read(): Nothing = error("Trying to call read() on write-only share")
    override fun <T> withRead(f: (Nothing) -> T): Nothing = error("Trying to call withRead() on write-only share")
    override suspend fun readAsMessage(task: Task<*>): Nothing =
        error("Trying to call readAsMessage() on write-only share")

    override fun <T> withWrite(f: (newValue: T, oldValue: Nothing?) -> W?): WriteOnlyShared<T> {
        return object : WriteOnlyShared<T>() {
            override suspend fun write(newValue: T) =
                projectedWrite(this@WriteOnlyShared, newValue, f, hasPreviousValue = false)
        }
    }

    context(ts: TaskScope)
    infix fun <OW> compose(other: WriteOnlyShared<OW>): WriteOnlyShared<Pair<W, OW>> {
        return object : WriteOnlyShared<Pair<W, OW>>() {
            override suspend fun write(newValue: Pair<W, OW>) = composedWrite(this@WriteOnlyShared, other, newValue)
        }
    }
}

typealias Shared<R> = ReadWriteShared<R, R>

class Const<R>(val value: R) : ReadOnlyShared<R>() {
    override suspend fun read(): R {
        return value
    }
}

class InMemorySDS<R>(private var value: R) : Shared<R>() {
    override suspend fun read(): R {
        return value
    }

    override suspend fun write(newValue: R) {
        value = newValue
    }
}

object CurrentTime : ReadOnlyShared<LocalDateTime>() {
    override suspend fun read(): LocalDateTime {
        return Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    }
}

object Null : WriteOnlyShared<Unit>() {
    override suspend fun write(newValue: Unit) {}
}

fun <R : Any> TaskScope.watch(sds: ReadWriteShared<R, *>): Task<R> {
    return createTask(kind = TaskKind.Watch) {
        sds.lock.withLock {
            sds.subscribe(this)
        }

        for (event in channel) {
            when (event) {
                is Event.Stop -> handleStop {
                    sds.removeSubscriber(this)
                }
                is Event.SDS.Publish -> {
                    sds.lock.withLock {
                        sds.readAsMessage(this)
                    }
                }
                is Event.SDS.ValueChanged<*> -> {
                    val value = event.value as R
                    this.value = unstableValue(value)
                }

                else -> {}
            }

            yield()
        }
    }
}

fun <R : Any> TaskScope.get(sds: ReadWriteShared<R, *>): Task<R> {
    return createTask(kind = TaskKind.Get) {
        // TODO: is it okay for the SDS value to change after sending the message to this task and before it has received it and constructed its task value? Or do we need to obtain the lock for the whole get function, like in update?
        sds.lock.withLock {
            sds.readAsMessage(this)
        }

        for (event in channel) {
            when (event) {
                is Event.Stop -> handleStop {}
                is Event.SDS.ValueChanged<*> -> {
                    this.value = stableValue(event.value as R)
                    break
                }

                else -> {}
            }

            yield()
        }
    }
}

fun <W : Any> TaskScope.set(sds: ReadWriteShared<*, W>, newValue: W): Task<W> {
    return createTask(kind = TaskKind.Set) {
        sds.lock.withLock {
            sds.writeWithMessage(newValue)
            this@createTask.value = stableValue(newValue)
        }

        for (event in channel) {
            if (event is Event.Stop) {
                handleStop {}
            }

            yield()
        }
    }
}

sealed class Option<out T>{
    data class Some<T>(val value: T) : Option<T>()
    object None : Option<Nothing>()
}

// update right now does not support conditionally writing the value to the SDS, depending on the result of applying f.
// if we instead say that if f returns null, we will not write the value, we remove the option for an SDS to be updated to the value null
// and be of a nullable type.
// instead, it is better to use an optional class for the result of f if we want to support conditional writing.
// if we do not want to support conditional writing, we can revert to the previous update implementation, which would remove
// a layer of abstraction from the result of the update function not present in any of the other functions.
fun <R, W : Any> TaskScope.update(sds: ReadWriteShared<R, W>, f: (R) -> Option<W>): Task<Option<W>> {
    return createTask(kind = TaskKind.Update) {
        sds.lock.withLock {
            sds.readAsMessage(this@createTask)

            for (event in channel) {
                when (event) {
                    is Event.Stop -> handleStop {}
                    is Event.SDS.ValueChanged<*> -> {
                        val newValue = f(event.value as R)
                        if (newValue is Option.Some) {
                            sds.writeWithMessage(newValue.value)
                        }
                        // newValue is either Option.Some, then we return it, or Option.None, then we return it as well
                        this@createTask.value = stableValue(newValue)
                        // no need to break out of the loop; setting the value to a stable value will stop the task
                        // by cancelling the channel if it is not in a composition, and will be canceled / stopped
                        // by its parent task if it is part of a composition
                    }

                    else -> {}
                }

                yield()
            }
        }
    }
}

fun <R, T : Any> withShared(initialValue: R, block: (Shared<R>) -> Task<T>): Task<T> {
    val s = InMemorySDS(initialValue)
    return block(s)
}
