package net.bramw.kotlintopmp.ktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.byValue
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.theapache64.rebugger.Rebugger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import net.bramw.kotlintopmp.ktop.Event
import net.bramw.kotlintopmp.ktop.Task
import net.bramw.kotlintopmp.ktop.TaskScope
import net.bramw.kotlintopmp.ktop.handleStop
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.random.Random
import dev.nucleusframework.composenativetray.tray.api.Tray as NucleusTray

const val ENABLE_BORDERS = false

val textBorderModifier = Modifier.border(width = 1.dp, color = if (ENABLE_BORDERS) Color.Red else Color.Transparent)
val rowBorderModifier = Modifier.border(width = 1.dp, color = if (ENABLE_BORDERS) Color.Blue else Color.Transparent)
val columnBorderModifier = Modifier.border(width = 1.dp, color = if (ENABLE_BORDERS) Color.Green else Color.Transparent)

enum class UIKind {
    View, Update, Enter
}

// childSteps is used to trigger recomposing of the relevant UI if a step task steps.
// This is done by using the childStep.redraw mutable state value as a key in the composition.
data class UITaskContainer(val runningTask: Task<*>, val childSteps: Set<Task<*>>)

private object TrayIcon : Painter() {
    override val intrinsicSize = Size(256f, 256f)

    override fun DrawScope.onDraw() {
        drawOval(Color.Green)
    }
}

class App(val ts: TaskScope) {
    internal val scope = CoroutineScope(Dispatchers.Main)
    internal val uiTasks = mutableStateListOf<UITaskContainer>()

    suspend fun addUITask(element: UITaskContainer): Boolean {
        return scope.async {
            uiTasks.add(element)
        }.await()
    }

    suspend fun removeUITask(element: UITaskContainer) {
        scope.launch {
            uiTasks.remove(element)
        }.join()
    }

    suspend fun startUITasks() {
        ts.startWithScope(scope, ts.ui.applicationTask)
    }

    val applicationTask: Task<Unit> = ts.createTask(name = "applicationTask") {
        awaitApplication {
            DisplayApp(uiTasks, ts)
        }

        println("Exiting main window task")

        for (event in channel) {
            if (event is Event.Stop) handleStop {}
        }
    }
}

fun getRandomColor() = Color(
    red = Random.nextInt(256), green = Random.nextInt(256), blue = Random.nextInt(256), alpha = 255
)

fun Modifier.applyIf(
    condition: Boolean, modifier: Modifier.() -> Modifier
): Modifier = if (condition) {
    then(modifier(Modifier))
} else {
    this
}


@OptIn(ExperimentalAtomicApi::class)
@Composable
context(t: Task<*>)
fun ApplicationScope.DisplayApp(uiTasks: SnapshotStateList<UITaskContainer>, taskScope: TaskScope) = with(t) {
    LaunchedEffect(Unit) {
        for (event in channel) {
            if (event is Event.Stop) handleStop {
                println("UI received stop, exiting")
                exitApplication()
            }
        }
    }

    var isVisible by remember { mutableStateOf(true) }

    MainWindow(onCloseRequest = {
        val count = taskScope.systemTasks.runningTasksCount.load()
        if (count > 0) isVisible = false
        else exitApplication()
    }, isVisible, onKeyEvent = { event ->
        if (event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
            isVisible = false
            true
        } else {
            false
        }
    }, uiTasks, taskScope)

    if (!isVisible) {
        ShowTray(TrayIcon, onOpen = {
            isVisible = true
        })
    }
}


@Composable
fun MainWindow(
    onCloseRequest: () -> Unit,
    visible: Boolean,
    onKeyEvent: (KeyEvent) -> Boolean,
    uiTasks: SnapshotStateList<UITaskContainer>,
    taskScope: TaskScope
) {
    Window(
        onCloseRequest = onCloseRequest, visible = visible, onKeyEvent = onKeyEvent
    ) {
        Column {
            // TODO: remove testing code
            Button(onClick = {
                println(taskScope.systemTasks.uiTaskValues)
            }) {
                Text("Test")
            }
            Text(uiTasks.size.toString())

            LazyColumn(
                // Make sure the lazy column element spans the whole width of the screen, regardless of the max width of its child elements.
                modifier = Modifier.border(width = 1.dp, color = Color.Green).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Recomposes all UI tasks whenever a UI task is removed.
                items(uiTasks, key = { it.runningTask.id }) {

                    // Recomposes only the task that has a new redraw value.
                    key(it.childSteps.map { s -> s.redraw.value }) {
                        Box(modifier = Modifier.padding(horizontal = 10.dp)) {
                            Box(
                                modifier = Modifier.border(
                                    width = 1.dp, color = Color.Black
                                ).padding(5.dp)
                            ) {
                                TraverseAndGenerateUI(it.runningTask, taskScope, true)
                            }
                        }
                    }
                }
            }
        }
    }

}


@Composable
fun ApplicationScope.ShowTray(trayIcon: Painter, onOpen: () -> Unit) {
    if (isTraySupported) {
        Tray(trayIcon, tooltip = "KTop", menu = {
            Item("Open", onClick = onOpen)
            Item("Exit", onClick = ::exitApplication)
        })
    } else {
        NucleusTray(
            trayIcon,
            tooltip = "KTop",
        ) {
            Item("Open", onClick = onOpen)
            Item("Exit", onClick = ::exitApplication)
        }
    }
}

@Composable
fun TextWithBorder(modifier: Modifier, text: String) {
    Text(modifier = modifier, text = text)
}

@Composable
fun TextWithBorder(text: String) {
    TextWithBorder(textBorderModifier, text)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenericDropdownMenu(list: Collection<Any>, value: Any, addPadding: Boolean, reset: Boolean, toString: (Any) -> String, saveOption: (Any) -> Unit = {}) {
    var expanded by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val dropdownState = rememberTextFieldState(toString(value))

    // dropdownState does not reinitialize if value changes. This will launch a coroutine everytime value changes
    // from one function call to another and set the dropdownState to the new value.
    LaunchedEffect(value, reset) {
        dropdownState.setTextAndPlaceCursorAtEnd(toString(value))
    }

    // Is called every time dropdownState is changed. Could be used to save the input?
//    LaunchedEffect(dropdownState) {
//        snapshotFlow { dropdownState.text.toString() }.collectLatest {
//            println("collected $it")
//        }
//    }

    ExposedDropdownMenuBox(
        expanded = expanded, onExpandedChange = { expanded = !expanded }) {
        OutlinedTextField(
            state = dropdownState,
            readOnly = true,
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .focusRequester(focusRequester)
                // Grab key event before it is handled by the Window onKeyEvent, to remove focus from this text field before closing the window.
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
                        // Remove the focus of the current textfield.
                        focusManager.clearFocus()
                        true
                    } else {
                        false
                    }
                }.applyIf(addPadding) {
                    padding(start = 10.dp)
                })

        ExposedDropdownMenu(
            expanded = expanded, onDismissRequest = { expanded = false }) {
            list.forEach { option ->
                DropdownMenuItem(
                    text = {
                    Text(toString(option))
                }, onClick = {
                    saveOption(option)
                    println("selected $option")
                    // TODO: somehow reset this state if value did not change, but a save action did occur for that SDS
                        // or don't - the behaviour right now persists local unsaved changes
                        // not a good idea - if your local changes compound, the difference between what is being rendered
                        // and the underlying value will become too large.
                    dropdownState.setTextAndPlaceCursorAtEnd(toString(option))
                    expanded = false
                }, contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
}

@OptIn(ExperimentalGridApi::class)
@Composable
internal fun GridScope.RemoveEntryButton(el: Any) {
    Button(
        modifier = Modifier.gridItem(alignment = Alignment.Center), onClick = {
            println("Removing entry $el")
        }) {
        Text("X")
    }
}

fun <T : Number> makeNumberInputTransformation(
    f: String.() -> T?, nullable: Boolean, showNotification: MutableState<Boolean>, hasError: MutableState<Boolean>, saveOption: (Any?) -> Unit
) = InputTransformation.byValue { current, proposed ->
    if (proposed.isEmpty()) {
        if (!nullable) {
            showNotification.value = true
            hasError.value = true
        }
        saveOption(null)
        proposed
    } else {
        proposed.toString().f()?.let { i ->
            println("parsed $i")
            saveOption(i)
            showNotification.value = false
            hasError.value = false
            proposed
        } ?: current
    }
}

