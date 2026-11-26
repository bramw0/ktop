package net.bramw.kotlintopmp.ktop

import kotlinx.coroutines.*
import net.bramw.kotlintopmp.ktop.sds.set
import net.bramw.kotlintopmp.ktop.ui.App
import net.bramw.kotlintopmp.ktop.ui.UIKind
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement

sealed class RunningTaskOperation {
    data class Add(val task: Task<*>) : RunningTaskOperation()
    data class Remove(val task: Task<*>) : RunningTaskOperation()
}


suspend fun taskScope(block: suspend TaskScope.() -> Unit) {
    val tScope = TaskScope()
    // TODO: should this be started here or not?
    tScope.ui.startUITasks()
    tScope.systemTasks.startTasks()
    tScope.block()

    // Do not wait until all children jobs have completed; this is unreliable since the join calls will only act on the jobs present when the child jobs are transformed into a list. In some cases, this is limited to just the jobs responsible for starting tasks, and not the jobs of those tasks themselves. These starting jobs will finish, unlike the jobs they started. The taskScope will then fall through, which is unintended behavior. Instead, wait on the top-level job of the coroutine scope and bind cancelling of the coroutine scope to a user action in order to handle exiting the taskScope.
//    tScope.scope.coroutineContext.job.children.toList().joinAll()
    tScope.scope.coroutineContext.job.join()

    // Stop all UI or other administrative tasks
    // TODO: only for testing - remove afterwards (https://stackoverflow.com/questions/28754627/check-whether-we-are-in-intellij-idea-debugger)
//    val isDebug: Boolean = ManagementFactory.getRuntimeMXBean().inputArguments.toString().indexOf("jdwp") >= 0
//    if (isDebug) {
//        uiScope.stopUITasks()
//        tScope.uiTasks.forEach {
//            if (!it.hasParent()) {
//                it.sendEvent(Stop)
//            }
//        }
//    }
    tScope.ui.scope.coroutineContext.job.join()
}


class TaskScope(val scope: CoroutineScope = CoroutineScope(Dispatchers.Default)) {
    @OptIn(ExperimentalAtomicApi::class)
    internal var nextTaskId: AtomicLong = AtomicLong(0)

    val ui = App(this)
    val systemTasks = SystemTasks(this, ui)

    @OptIn(ExperimentalAtomicApi::class)
    fun <T : Any> createTask(
        initialValue: Value<T>? = null,
        children: Set<Task<*>> = emptySet(),
        kind: TaskKind = TaskKind.Custom,
        uiKind: UIKind? = null,
        name: String? = null,
        work: WorkFunction<T>
    ): Task<T> {
        val taskName = name ?: run {
            // TODO: remove eventually
            val stackTrace: StackTraceElement =
                Thread.currentThread().stackTrace.firstOrNull { it.fileName == "main.kt" }
                    ?: Thread.currentThread().stackTrace[3]
            "${stackTrace.methodName} - ${stackTrace.fileName}:${stackTrace.lineNumber}"
        }
        val id = nextTaskId.fetchAndIncrement()
        println("Created task $id: $taskName - $kind")

        // If there are any children, they are automatically in a composition since the children are the tasks that the combinator 'manages' in the composition.
        children.forEach {
            it.inComposition = true
        }

        return Task(
            id, taskName, children = children, initialValue = initialValue, kind = kind, uiKind = uiKind, work = work
        )
    }

    suspend fun startTask(task: Task<*>) = scope.launch(CoroutineName("start task: ${task.name}")) {
        task.start(scope)
    }.join()

    suspend fun startWithScope(scope: CoroutineScope, task: Task<*>) = scope.launch {
        wrapWithRunningTask(task).start(scope)
    }.join()

    suspend fun start(vararg tasks: Task<*>) = tasks.forEach { startWithScope(this.scope, it) }

    fun wrapWithRunningTask(task: Task<*>): Task<RunningTaskOperation> {
        return createTask(kind = TaskKind.Wrapper, name = "wrapWithRunningTask: ${task.name}") {
            task.runningTasksHandler = createRunningTasksHandler(task)

            startTask(task)
            println("task ${task.id}: ${task.name} has started!")
            this.value = stableValue(task)
        } step ifStable {
            // The signature does not have to know about the running tasks handler, so we can set it after creating the signature.
            // We do not care about the return value of the set for now.
            set(systemTasks.runningTasksSDS, RunningTaskOperation.Add(it))
        }
    }

    fun createRunningTasksHandler(task: Task<*>): (Throwable?) -> Unit = {
        // Does not use the start combinator since that would cause an infinite loop of set tasks with running task handlers that would recreate the set task.
        set(systemTasks.runningTasksSDS, RunningTaskOperation.Remove(task)).start(scope)
    }
}