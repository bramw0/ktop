package net.bramw.kotlintopmp

import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import net.bramw.kotlintopmp.ktop.*
import net.bramw.kotlintopmp.ktop.sds.*
import net.bramw.kotlintopmp.ktop.Option.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

fun <T : Any> log(name: String): (Event.ValueChanged<T>) -> Value<T>? {
    return {
        println("task ${it.taskId} ($name): value changed to ${it.value}")
        it.value
    }
}

fun <T : Any> debug(msg: String): (Event.ValueChanged<T>) -> Value<T>? {
    return {
        println(msg + " for i = ${it.value} succeeded")
        it.value
    }
}


suspend fun main() {
    /*
    taskScope {
//        val t1 = createTask {
//            value = unstableValue("Der")
//            delay(100.milliseconds)
//            value = null
//            delay(100.milliseconds)
//            value = stableValue("Die")
//
//            for (event in channel) {
//                if (event is Event.Stop) handleStop {}
//                yield()
//            }
//        }
//
//        val s: Task<String> = t1 step ifStable { pure(it + "HAHAHA") }
//
//        val t2 = createTask {
//            value = unstableValue("WWW")
//            delay(50.milliseconds)
//            value = null
//            delay(150.milliseconds)
//            value = stableValue("XXX")
//
//            for (event in channel) {
//                if (event is Event.Stop) handleStop {}
//                yield()
//            }
//        }
//
//        val t3 = t1 transValue {
//            it.value?.let { v ->
//                if (v.isStableValue()) stableValue(v.inner + " stable!") else unstableValue(v.inner + " transformed!")
//            } ?: run {
//                unstableValue("DWA")
//            }
//        }
//
//        val t4 = t1 seq {
//            pure(it!!.inner + "HAHAHA")
//        }
//
//        val parallel = t1 and t2
//
//        val or = t1 or t2

//         Generating a UI requires a value to display; in the case of step, this value is taken from the step task itself instead of the correct child.
//        val stopper: Task<Int> = viewInformation(15) step onAction(UserAction.Continue) {
//            pred { true }
//            then {
//                scope.cancel("#canceled")
//                pure(it)
//            }
//        }

        val stopper: Task<Int> = viewInformation(15)

//        // TODO: DONE - next look at how to handle displaying continuation actions and to whom you should send the continuation action
        val tester: Task<Int> = viewInformation(10) step onAction(UserAction.Continue) {
            println("tester: Continued with value: $it")
            pure(20)
        }

        val tester2 = tester step onAction(UserAction.Continue) {
            println("tester2: Continued with value: $it")
            pure(30)
        }
//        val tester2 = tester step ifStable {
//            println("tester2: Continued with value: $it")
//            pure(30)
//        }

        start(tester and stopper transValue log("andtester"), tester2)

        val updater = updateInformation(Color.RED)
        val mapS = InMemorySDS(mapOf(Color.RED to Color.BLUE))
        val updater2 = updateSharedInformation(mapS)
        val viewer2 = updateSharedInformation(mapS)

        val updater3 = updateInformation(listOf(Color.RED, Color.BLUE))
        val tmp = Family(
                setOf(
                    Person(listOf("bram", "weessies"), 22, Color.RED)
                ), House(7329), true
            )
        val s = InMemorySDS(tmp)
        val updater4 = updateSharedInformation(s)
        val viewer = updateSharedInformation(s)
        val updater5 = updateInformation(A.B)
        start(
//            updater,
//            updater2,
//            updater3,
            updater4,
//            updater5,
            viewer)
//            viewer2)

        val uiTest =
            viewInformation(setOf(mapOf(Color.GREEN to 5, Color.BLUE to 8), mapOf(Color.RED to 10, Color.GREEN to 15)))

        val uiTest3 =
            viewInformation(mapOf(Color.GREEN to Color.RED, Color.RED to Color.BLUE, Color.BLUE to Color.GREEN))

        val c = InMemorySDS(Color.RED)
        val uiTest4 = viewSharedInformation(c)
        val updateTest: Task<Option<Color>> = repeatForever {
            wait(3.seconds) step ifStable {
                update(c) {
                    Some(Color.entries[(it.ordinal + 1) % 3])
                }
            }
        }

        val f1 = Family(
            setOf(
                Person(listOf("bram", "weessies"), 22, Color.RED)
            ), House(7329), married = true
        )
        val f2 = f1.copy(people = f1.people + Person(listOf("ab", "bc"), 35, Color.BLUE), house = House(1125), married = false)

        val f = InMemorySDS(f1)
        val uiTest5 = viewSharedInformation(f)

        val updateTest2: Task<Option<Family>> = repeat(10) { i ->
            wait(5.seconds) step ifStable {
                update(f) {
                    Some(if ((i % 2) == 0) f1 else f2)
                }
            }
        }

        val uiTest6 = viewInformation(Container(20, "Hello"))

        val uiTest2 = viewInformation(10)

//        start(
//            uiTest transValue log("uiTest"),
//            uiTest2 transValue log("uiTest2"),
//            uiTest3 transValue log("uiTest3"),
//            uiTest4 transValue log("uiTest4"),
//            updateTest transValue log("updateTest"),
//            uiTest5 transValue log("uiTest5"),
//            updateTest2 transValue log("updateTest2"),
//            uiTest6 transValue log("uiTest6")
//        )

//        start(s transValue log("s"))
//        start(parallel transValue log("parallel"))
//        start(t3 transValue log("t3"))
//        start(or transValue log("or"))
//        start(t4 transValue log("t4"))
    }

     */

    println("Exited task scope 1")

    val localDateSDS = object : Shared<LocalDate>() {
        private var value: LocalDate = LocalDate(2026, 9, 17)
        override suspend fun write(newValue: LocalDate) {
            value = newValue
        }

        override suspend fun read(): LocalDate {
            return value
        }
    }

    fun createSds(): Shared<Int> {
        return object : Shared<Int>() {
            private var value = 0

            override suspend fun write(newValue: Int) {
                value += newValue
            }

            override suspend fun read(): Int = value
        }

    }

    val sdsA = createSds()
    val sdsB = createSds()
    val sdsC = createSds()

    taskScope {
        val d = set(localDateSDS, LocalDate(2026, 9, 18))
        val nextNewDate = get(localDateSDS) transValue {
            println("Read local date!")
            it.value
        } step ifStable { date ->
            pure(date.plus(DatePeriod(days = 1))) step ifStable { nextDate ->
                pure(nextDate.plus(DatePeriod(days = 1)))
            }
        }

        val t = get(CurrentTime)
        val currentDate = CurrentTime.withRead { it.date }
        val a = get(localDateSDS) transValue {
            println("Read a!")
            it.value
        }

        val newD = get(currentDate)


        val sdsAB = sdsA compose sdsB
        val sdsBC = sdsB compose sdsC

        val repeatCount = 100
        val repeatResult = (1..repeatCount).sum()

        fun checker(prefix: String, first: Int, second: Int): Task<Int> {
            val l = first + second
            println("$prefix: $l")
            println("$prefix: first=${first} == $repeatResult?")
            assert(first == repeatResult)
            println("$prefix: second=${second} == ${repeatResult * 2}?")
            assert(second == repeatResult * 2)
            return pure(l)
        }

        fun setter(sds: Shared<Pair<Int, Int>>, name: String, i: Int): Task<Pair<Int, Int>> {
            println("lhs: $name writing $i")
            println("rhs: $name writing $i")
            return set(sds, Pair(i, i)) transValue debug("set($name, Pair(i, i))") step ifStable {
                get(sds) transValue debug("get($name)")
            }
        }

        val sdsTester = withShared(repeatCount) { sds ->
            fun repeat(): Task<Pair<Int, Int>> {
                return get(sds) transValue debug("get(sds)") step ifStable { i ->
                    set(sds, i - 1) transValue debug("set(sds, i - 1)") step ifStable {
                        (setter(sdsAB, "sdsAB", i) and setter(sdsBC, "sdsBC", i)) step ifStable {
                            val ab = it.first
                            val bc = it.second

                            println("lhs: sdsAB read ${ab.first}")
                            println("rhs: sdsAB read ${ab.second}")

                            println("lhs: sdsBC read ${bc.first}")
                            println("rhs: sdsBC read ${bc.second}")

                            if (i == 1) {
                                checker("sdsAB", ab.first, ab.second) and checker("sdsBC", bc.second, bc.first)
                            } else {
                                println("Calling repeat for i = $i")
                                repeat()
                            }
                        }
                    }
                }
            }
            repeat()
        }


        // TODO: DONE - should we stop every UI task upon closing of the main UI window? If so, how do we correctly propagate up the task tree that every UI task has stopped?
        // no, we should not. The UI is supposed to only be a (read-only) mirror of the currently running tasks, not the manager. The user can send actions to the tasks, but no more.
//        val uiTest: Task<Int> = createTask {
//            delay(1000.milliseconds)
//            this.value = stableValue(Unit)
//        } step ifStable {
//            println("Going to view 5!")
//            viewInformation(5) step onAction(UserAction.Continue) {
//                then {
//                    viewInformation(15)
//                }
//            }
//        }

//        val uiTest = viewInformation(listOf(Color.GREEN, Color.RED, Color.BLUE, Color.GREEN))
//        val uiTest =
//            viewInformation(setOf(mapOf(Color.GREEN to 5, Color.BLUE to 8), mapOf(Color.RED to 10, Color.GREEN to 15)))

        val uiTest =
            viewInformation(SuperAwesome(Super(Container("Hello", 15))))

        val uiTest3 =
            viewInformation(mapOf(Color.GREEN to Color.RED, Color.RED to Color.BLUE, Color.BLUE to Color.GREEN))

        val c = InMemorySDS(Color.RED)
        val uiTest4 = viewSharedInformation(c)
        val updateTest: Task<Option<Color>> = repeatForever {
            wait(3.seconds) step ifStable {
                update(c) {
                    Some(Color.entries[(it.ordinal + 1) % 3])
                }
            }
        }

        val f1 =
            Family(
                setOf(
                    Person(listOf("Bram", "Weessies"), 23, favouriteColor = Color.BLUE)
                ),
                House(6635),
                married = false
            )
        val f2 = f1.copy(people = f1.people + Person(listOf("ab", "bc"), 35, favouriteColor = Color.RED), house = House(1125), married = false)

        val f = InMemorySDS(f1)
        val uiTest5 = viewSharedInformation(f)
//        val updateTest2: Task<Option<Family>> = repeat(10) { i ->
//            wait(5.seconds) step ifStable {
//                update(f) {
//                    Some(if ((i % 2) == 0) f1 else f2)
//                }
//            }
//        }

        val uiTest6 = viewInformation(Container(20, "Hello"))

        val uiTest2 = viewInformation(10)

        val watcher = watch(sdsA) transValue log("sdsA") step onValue {
                if ((it.isStableValue() || it.isUnstableValue()) && it.inner == repeatResult) {
                    pure(it.inner)
                } else {
                    null
                }
        }

        start(uiTest transValue log("uiTest"))
        start(uiTest2 transValue log("uiTest2"))
        start(uiTest3 transValue log("uiTest3"))
        start(uiTest4 transValue log("uiTest4"))
//        start(updateTest transValue log("updateTest"))
        start(uiTest5 transValue log("uiTest5"))
//        start(updateTest2 transValue log("updateTest2"))
        start(uiTest6 transValue log("uiTest6"))

//        start(d transValue log("d"))
//        start(nextNewDate transValue log("nextNewDate"))
//        start(t transValue log("t"))
//        start(newD transValue log("newD"))
//        start(a transValue log("a"))
//        start(sdsTester transValue log("sdsTester"))
//        start(watcher)

        delay(1000.milliseconds)
        println("Started")
    }

    println("Exited task scope 2")
}

enum class Color(val rgb: Int) {
    RED(0xFF0000), GREEN(0x00FF00), BLUE(0x0000FF)
}

data class Person(val name: List<String>, val age: Int?, val favouriteColor: Color?)
data class House(val post: Int)
data class Family(val people: Set<Person>, val house: House, val married: Boolean?)

data class Container<T, V>(val inner: T, val outer: V)

data class Super<T>(val c: Container<T, Int>)

data class SuperAwesome(val s: Super<String>)

class A private constructor(name: String) {
    companion object {
        val B = A("Boe")
    }
}