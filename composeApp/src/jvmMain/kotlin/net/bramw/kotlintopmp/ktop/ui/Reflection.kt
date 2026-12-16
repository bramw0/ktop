package net.bramw.kotlintopmp.ktop.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.byValue
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import net.bramw.kotlintopmp.ktop.*
import net.bramw.kotlintopmp.ktop.Event.User
import net.bramw.kotlintopmp.ktop.Option
import net.bramw.kotlintopmp.ktop.Option.None
import net.bramw.kotlintopmp.ktop.Option.Some
import net.bramw.kotlintopmp.ktop.sds.update
import kotlin.reflect.*
import kotlin.reflect.full.*
import kotlin.reflect.jvm.jvmErasure

fun KType.serialize(allMembers: Boolean = false, v: Any? = null): String {
    val clazz = this@serialize.jvmErasure
    val properties = if (allMembers) clazz.memberProperties else clazz.declaredMemberProperties
    val base = buildString {
        append(this@serialize.serializeTypeArguments())
    }
    return if (properties.isEmpty()) {
        base
    } else {
        buildString {
            append(base)
            append("(")
            properties.forEachIndexed { index, it ->
                append(it.name)
                append("=")
                if (v != null) {
                    append(it.call(v))
                } else {
                    append(it.returnType.serialize(allMembers))
                }
                if (index < properties.size - 1) append(", ")
            }
            append(")")
        }
    }
}

internal fun KType.serializeTypeArguments(): String {
    val clazz = this.jvmErasure
    val base = buildString {
        append(clazz.simpleName ?: "Anonymous")
        if (this@serializeTypeArguments.isMarkedNullable) append("?")
    }

    return if (this.arguments.isEmpty()) {
        base
    } else {
        buildString {
            append(base)
            append("<")
            this@serializeTypeArguments.arguments.forEachIndexed { index, it ->
                append(clazz.typeParameters[index].name)
                append("=")
                it.type?.let { t ->
                    append(t.serializeTypeArguments())
                } ?: append("*")
                if (index < this@serializeTypeArguments.arguments.size - 1) append(", ")
            }
            append(">")
        }
    }
}

internal fun buildEnumString(v: Any?, c: KClass<*>): String {
    return v?.let {
        buildString {
            append(c.simpleName)
            append(".")
            val name: String? = c.memberProperties.find { it.name == "name" }?.let {
                it.call(v) as? String
            }
            append(name)
            if (c.declaredMemberProperties.isNotEmpty()) {
                append("(")
                c.declaredMemberProperties.forEachIndexed { index, prop ->
                    append(prop.name)
                    append("=")
                    append(prop.call(v))
                    if (index < c.declaredMemberProperties.size - 1) append(", ")
                }
                append(")")
            }
        }
    } ?: null.toString()
}

typealias MutableArgumentMap = MutableMap<Any?, Any?>
typealias ArgumentMap = Map<Any?, Any?>

internal val KClass<*>.isBuiltin: Boolean
    get() = isEnum || isSubclassOf(MutableSet::class) || isSubclassOf(
        Set::class
    ) || isSubclassOf(MutableList::class) || isSubclassOf(
        List::class
    ) || isSubclassOf(MutableMap::class) || isSubclassOf(Map::class) || isPrimitive

// KType can only be created if it does not contain a star projection anywhere, its parameters do not contain passed generic type parameters, and it has a public primary constructor
val KType.canBeCreated: Boolean
    get() = !arguments.any { t -> t.type == null } && (jvmErasure.isBuiltin || (jvmErasure.primaryConstructor?.let {
        it.visibility == KVisibility.PUBLIC && it.valueParameters.map { p -> p.type }.all { type ->
            !type.arguments.any { t -> t.type?.classifier is KTypeParameter } &&
                    (type.jvmErasure.isBuiltin || type.canBeCreated)
        }
    } ?: run {
        println("$jvmErasure.primaryConstructor = null")
        false
    }))

// No need to check all children of the type; this will be done through RecursiveGenerateView.
// Without that check we can still view all other types that can be viewed, and only the types that cannot
// be viewed will display an error.
val KType.canBeViewed: Boolean
    get() = !arguments.any { t -> t.type == null || t.type?.classifier is KTypeParameter }
//            && (jvmErasure.isBuiltin || (jvmErasure.declaredMemberProperties.map { p -> p.returnType }
//        .all { type ->
//            !type.arguments.any { t -> t.type?.classifier is KTypeParameter }
//        }))


fun KType.actualType(parent: KType): KType {
    return if (classifier is KTypeParameter) {
        val i = parent.jvmErasure.typeParameters.indexOf(classifier as KTypeParameter)
        if (i > -1 && i < parent.arguments.size) {
            val type = parent.arguments[i]
            type.type ?: this
        } else {
            this
        }
    } else {
        this
    }
}

val KClass<*>.isPrimitive: Boolean
    get() = javaPrimitiveType != null || isSubclassOf(String::class)

val KClass<*>.isEnum: Boolean
    get() = java.isEnum && isSubclassOf(Enum::class)

const val BUILTIN: String = "builtin"

fun KType.createInstance(args: ArgumentMap?, name: String = BUILTIN): Option<Any?> {
//    println("$args")
    return if (args == null) {
        println("cannot create $jvmErasure - args ($args) == null")
        None
    } else if (!canBeCreated) {
        println("cannot create $jvmErasure - no constructor available or it contains types that cannot be created")
        None
    } else if (jvmErasure.isPrimitive) {
        // primitive values will have already been filled in and enum values will have been created
        // already
        createPrimitive(args, name)
    } else if (jvmErasure.isEnum) {
        createEnum(args, name)
    } else if (jvmErasure.isSubclassOf(Collection::class)) {
        createCollection(args, name)
    } else if (jvmErasure.isSubclassOf(Map::class)) {
        createMap(args, name)
    } else {
        createCustom(args)
    }
}

private fun KType.ifKeyExists(
    args: ArgumentMap, name: String, block: () -> Option<Any?>
): Option<Any?> {
    return if (args.containsKey(name)) {
        block()
    } else {
        println("Cannot create instance of $this - cannot find key: $name")
        None
    }
}

private fun KType.isValidInstance(
    v: Any?
): Boolean {
    return if ((isMarkedNullable && (v == null || (v::class == jvmErasure))) || (!isMarkedNullable && (v != null && v::class == jvmErasure))) {
        true
    } else {
        println("passed in value $v != required type $jvmErasure")
        false
    }
}

fun createEnumVariant(c: KClass<*>, name: String): Option<Any?> {
    val variant = c.java.enumConstants.find { variant ->
        (variant as Enum<*>).name == name
    }

    return if (variant != null) {
        Some(variant)
    } else {
        println("no enum constant with name $name could be found for $c")
        None
    }
}

private fun KType.createPrimitive(
    args: ArgumentMap, name: String
): Option<Any?> {
    return ifKeyExists(args, name) {
        val v = args[name]

        if (!isValidInstance(v)) None
        else Some(args[name])
    }
}

private fun KType.createEnum(
    args: ArgumentMap, name: String
): Option<Any?> {
    return ifKeyExists(args, name) {
        val v = args[name]

        if (!isValidInstance(v)) None
        else Some(v)

        // Enum variants are final instances of the Enum class - you cannot create an instance of them.
        // TODO: test what happens with top-level enum variant
//        else if (v != null) {
//            createEnumVariant(jvmErasure, (v as Enum<*>).name)
//        } else if (isMarkedNullable) {
//            Some(v)
//        } else {
//            None
//        }
    }
}

private fun <T> applyTransformation(type: KType, collection: Collection<T>?, mapF: (T) -> Option<Any?>): Option<Any?> {
    val values = collection?.map { s ->
        mapF(s)
    }?.filterIsInstance<Some<*>>()?.map { s ->
        s.value
    }

    return if (values != null) {
        if (values.size == collection.size) {
            if (type.jvmErasure.isSubclassOf(Set::class)) {
                Some(values.toMutableSet())
            } else {
                Some(values.toMutableList())
            }
        } else {
            println("not all collection entries could be created for type $type")
            None
        }
    } else if (type.isMarkedNullable) {
        Some(values)
    } else {
        println("no collection entries could be created for type $type")
        None
    }
}

private fun KType.createCollection(
    args: Map<Any?, Any?>, name: String
): Option<Any?> {
    return ifKeyExists(args, name) {
        if (args[name] is Collection<*>) {
            val argsCollection = args[name] as Collection<*>

            if (argsCollection.isEmpty()) {
                Some(args[name])
            } else {
                arguments.last().type?.let { elType ->
                    if (elType.jvmErasure.isPrimitive) {
                        // is primitive type, enum or string
                        argsCollection.forEach { v ->
                            if (!elType.isValidInstance(v)) {
                                return@let None
                            }
                        }

                        // Always create a new collection instance so the created type does not use the same collection instance
                        // as the one in args. Otherwise, when you update the args, you will update the previously created type as well
                        // since the collection in args and the previously created type are the same and at the same memory location.

                        if (argsCollection is Set<*>) {
                            Some(argsCollection.toMutableSet())
                        } else {
                            Some(argsCollection.toMutableList())
                        }
                    } else if (elType.jvmErasure.isEnum) {
                        argsCollection.forEach { v ->
                            if (!elType.isValidInstance(v)) {
                                return@let None
                            }
                        }

                        if (argsCollection is Set<*>) {
                            Some(argsCollection.toMutableSet())
                        } else {
                            Some(argsCollection.toMutableList())
                        }

//                        val el = argsCollection.last()
//                        if (el is String) {
//                            val collection = args[name] as? Collection<String>
//                            applyTransformation(this, collection) { s ->
//                                createEnumVariant(elType.jvmErasure, s)
//                            }
//                        } else {
//                            println("$el is not a string - cannot create instance of enum $elType")
//                            None
//                        }
                    } else {
                        // is a custom class
                        val el = argsCollection.last()
                        if (el is Map<*, *>) {
                            val collection = args[name] as? Collection<ArgumentMap>
                            applyTransformation(this, collection) { m ->
                                elType.createInstance(m)
                            }
                        } else {
                            println("$el is not a Map - cannot create instance of $elType")
                            None
                        }
                    }
                } ?: None
            }
        } else {
            println("args[\"$name\"] is not a collection - it should be a collection")
            None
        }

    }
}

private fun KType.maybeTransform(v: Any?, doMap: Boolean): Option<Any?> {
    return if (doMap && v is Map<*, *>) {
        createInstance(v as? ArgumentMap)
    } else if (doMap && v is Collection<*>) {
        val elType = arguments.last()
        elType.type?.let { t ->
            Some(v.map {
                if (it is Map<*, *>) {
                    t.createInstance(it as? ArgumentMap)
                } else {
                    it
                }
            })
        } ?: None
    } else if (!doMap) {
        if (!isValidInstance(v)) {
            None
        } else {
            Some(v)
        }
    } else {
        println("$v is not a Map - cannot create instance of $this")
        None
    }
}


private fun KType.createMap(
    args: Map<Any?, Any?>, name: String
): Option<Any?> {
    return ifKeyExists(args, name) {
        if (args[name] is Map<*, *>) {
            val argsMap = args[name] as Map<*, *>
            if (argsMap.isEmpty()) {
                Some(argsMap.toMutableMap())
            } else {
                val types = arguments.takeLast(2)
                val keyType = types[0].type!!
                val valueType = types[1].type!!

                val mapKeys = !keyType.jvmErasure.isPrimitive && !keyType.jvmErasure.isEnum
                val mapValues = !valueType.jvmErasure.isPrimitive && !valueType.jvmErasure.isEnum

                val values = argsMap.map { entry ->
                    Pair(keyType.maybeTransform(entry.key, mapKeys).also { tmp ->
                        if (tmp is None) return@ifKeyExists None
                    }, valueType.maybeTransform(entry.value, mapValues).also { tmp ->
                        if (tmp is None) return@ifKeyExists None
                    })
                }.filter { (k, v) ->
                    k is Some && v is Some
                }.associate { (k, v) ->
                    Pair((k as Some).value, (v as Some).value)
                }

                if (values.isNotEmpty()) {
                    Some(values.toMutableMap())
                } else {
                    println("no map entries could be created for custom class $this")
                    None
                }
            }
        } else {
            println("args[\"$name\"] is not a map - it should be a map")
            None
        }
    }
}

private fun KType.createCustom(
    args: Map<Any?, Any?>
): Option<Any?> {
    val c = jvmErasure

    val result = c.primaryConstructor?.let resultLet@{
        val conArgs: Map<KParameter, Any?> = buildMap {
            it.valueParameters.forEach { p ->
                if (args.containsKey(p.name)) {
                    val actualType = p.type.actualType(this@createCustom)

                    if (actualType.arguments.any { t -> t.type?.classifier is KTypeParameter }) {
                        println("$p contains a forwarded generic type parameter; this is not supported as instances of this type cannot be created reflectively")
                        return@resultLet None
                    } else if (actualType.arguments.any { t -> t.type == null }) {
                        println("$p contains a star-projected type parameter; this is not supported as instances of this type cannot be created")
                        return@resultLet None
                    }

                    // We want to use args if we are creating a builtin type, but args[p.name] if we are creating a custom class
                    val instance = if (!actualType.jvmErasure.isSubclassOf(Map::class) && args[p.name] is Map<*, *>) {
                        actualType.createInstance(args[p.name] as? ArgumentMap?, p.name!!)
                    } else {
                        actualType.createInstance(args, p.name!!)
                    }

                    if (instance is Some) {
                        put(p, instance.value)
                    } else {
                        return@resultLet None
                    }
                } else {
                    println("$c - could not find key: ${p.name}")
                    return@resultLet None
                }
            }
        }

        return@resultLet try {
            Some(it.callBy(conArgs))
        } catch (e: Exception) {
            Some(e)
        }
    } ?: run {
        println("$jvmErasure contains no primary constructor")
        None
    }

    return when (result) {
        is Some if result.value is Exception -> {
            println("Could not create type $this: ${result.value}")
            None
        }

        is None -> {
            println("Could not create type $this")
            None
        }

        else -> {
            result
        }
    }
}

// TODO: does this cover all classes and correctly handle nullable types?
fun KType.generateArgs(value: Any?, name: Any? = BUILTIN, isTopLevel: Boolean = true): Option<Any?> {
    return if (jvmErasure.isPrimitive) {
        if (isTopLevel) {
            Some(mutableMapOf(name to value))
        } else {
            Some(value)
        }
    } else if (jvmErasure.isEnum) {
        if (isTopLevel) {
            Some(mutableMapOf(name to value))
        } else {
            Some(value)
        }
    } else if (jvmErasure.isSubclassOf(Collection::class)) {
        val elType = arguments.last()
        elType.type?.let { t ->
            val mapped = (value as Collection<*>?)?.map {
                t.generateArgs(it, isTopLevel = false)
            }?.filterIsInstance<Some<*>>()?.map { s ->
                s.value
            }
            // is already a mutable arraylist under the hood, can be cast again to a mutable list

            if (jvmErasure.isSubclassOf(Set::class)) {
                if (isTopLevel) {
                    Some(mutableMapOf(name to mapped?.toMutableSet()))
                } else {
                    Some(mapped?.toMutableSet())
                }
            } else {
                if (isTopLevel) {
                    Some(mutableMapOf(name to mapped))
                } else {
                    Some(mapped)
                }
            }
        } ?: None
    } else if (jvmErasure.isSubclassOf(Map::class)) {
        val types = arguments.takeLast(2)
        val keyType = types[0]
        val valueType = types[1]
        keyType.type?.let { kT ->
            valueType.type?.let { vT ->
                val newMap = (value as Map<*, *>?)?.map { (key, value) ->
                    Pair(kT.generateArgs(key, isTopLevel = false), vT.generateArgs(value, isTopLevel = false))
                }?.filter { (k, v) ->
                    k is Some && v is Some
                }?.associate { (k, v) ->
                    Pair((k as Some).value, (v as Some).value)
                }
                // is already a mutable map under the hood but read-only map is returned, can be cast again to a mutable map

                if (isTopLevel) {
                    Some(mutableMapOf(name to newMap))
                } else {
                    Some(newMap)
                }
            }
        } ?: None
    } else {
        val props = jvmErasure.declaredMemberProperties.associateBy { it.name }

        jvmErasure.primaryConstructor?.let {
            Some(mutableMapOf<Any?, Any?>().apply {
                it.valueParameters.mapNotNull { p ->
                    props[p.name]
                }.forEach { p ->
                    val actualType = p.returnType.actualType(this@generateArgs)
                    val v = actualType.generateArgs(value = p.call(value), name = p.name, isTopLevel = false)
                    if (v is Some) {
                        put(p.name, v.value)
                    } else {
                        return None
                    }
                }
            })
        } ?: None
    }
}


@OptIn(ExperimentalGridApi::class)
@Composable
internal fun GenerateCollectionView(type: KType, v: Collection<*>) {
    val elType = type.arguments.last().type

    elType?.let { t ->
        Grid(
            modifier = Modifier.border(width = 1.dp, color = Color.Black).padding(5.dp),

            config = {
                rowGap(10.dp)
                // Scale the column size to the content.
                column(GridTrackSize.Auto)
            }) {

            var isCollection by remember { mutableStateOf(false) }

            v.forEachIndexed { i, el ->
                el?.let { nnEl ->
                    if (i == 0) {
                        if (nnEl::class.isSubclassOf(Collection::class) || nnEl::class.isSubclassOf(Map::class)) {
                            isCollection = true
                        }
                    }
                    Box(
                        // Align the resulting UI elements in the center of the grid cell
                        Modifier.gridItem(alignment = Alignment.Center)
                    ) {
                        RecursiveGenerateView(t, nnEl)
                    }


                    if (i < v.size - 1) {
                        HorizontalDivider(
                            modifier = Modifier.gridItem(columnSpan = 1),
                            thickness = 1.dp,
                            color = if (isCollection) Color.Red else DividerDefaults.color
                        )

                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalGridApi::class)
@Composable
internal fun GenerateMapView(type: KType, v: Map<*, *>) {
    // Two possible ways: list all entries row by row, with the key and value in a single row.
    // Or: list all keys in a column row by row and list all values in a column row by row. This makes sure that all the values start at the same X position on the screen.
    Grid(
        config = {
            columnGap(10.dp)
            rowGap(10.dp)

            column(GridTrackSize.Auto)
            column(GridTrackSize.Auto)
        }) {
        val entryTypes = type.arguments.takeLast(2)
        val keyType = entryTypes[0].type
        val valueType = entryTypes[1].type
        v.entries.forEachIndexed { i, entry ->
            Box(
                Modifier.gridItem(alignment = Alignment.Center)
            ) {
                keyType?.let { t ->
                    entry.key?.let { k ->
                        RecursiveGenerateView(t, k)
                    } ?: TextWithBorder("Cannot update empty key $i")
                } ?: TextWithBorder("Key type is a star projection")
            }

            Box(
                Modifier.gridItem(alignment = Alignment.Center)
            ) {
                valueType?.let { t ->
                    entry.value?.let { nnValue ->
                        RecursiveGenerateView(t, nnValue)
                    } ?: TextWithBorder("Cannot update empty value $i")
                } ?: TextWithBorder("Value type is a star projection")
            }

            if (i < v.entries.size - 1) {
                HorizontalDivider(
                    modifier = Modifier.gridItem(columnSpan = 2), thickness = 1.dp
                )
            }
        }
    }
}

@Composable
internal fun GenerateCustomView(type: KType, v: Any?, c: KClass<*>) {
    FlowColumn(
        modifier = columnBorderModifier,
//        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // TODO: migrate to c.primaryConstructor; if c does not have a primary constructor, fall back to declaredMemberProperties and display that you are viewing the member properties instead of the constructor - this would make sense since you always want to be able to view the object, it does not matter if you cannot update it if you are calling recursiveGenerateView
//        c.primaryConstructor?.let {
//            it.parameters.forEach { p ->
//                val returnType = run {
//                    // KType.jvmErasure returns class kotlin.Any if it is called on a type parameter. Therefore, get the actual runtime type of the type parameter from the container KType and use that instead.
//                    if (p.type.classifier is KTypeParameter) {
//                        val param = p.type.classifier as KTypeParameter
//                        val i = c.typeParameters.indexOf(param)
//                        if (i > -1 && i < type.arguments.size) {
//                            return@run type.arguments[i].type
//                                ?: p.type // If it is a star projection, it will display Any using its original return type
//                        }
//                    }
//
//                    p.type
//                }
//
//                if (returnType.jvmErasure.javaPrimitiveType != null || returnType.jvmErasure.isSubclassOf(String::class)) {
//                    // Show primitive values inline
//                    FlowRow {
//                        TextWithBorder("${it.name}: ${returnType.serializeTypeArguments()}")
//                        val newV = it.call(v)
//                        println("${it.name}=$newV")
//                        recursiveGenerateView(returnType, newV)
//                    }
//                } else {
//                    TextWithBorder("${it.name}: ${returnType.serializeTypeArguments()}")
//                    FlowRow(modifier = rowBorderModifier.padding(start = 10.dp)) {
//                        val newV = it.call(v)
//                        println("${it.name}=$newV")
//                        recursiveGenerateView(returnType, newV)
//                    }
//                }
//            }
//        } ?:
        c.declaredMemberProperties.forEach {
            val returnType = it.returnType.actualType(type)

            if (returnType.jvmErasure.javaPrimitiveType != null || returnType.jvmErasure.isSubclassOf(String::class)) {
                // Show primitive values inline
                FlowRow {
                    TextWithBorder("${it.name}: ${returnType.serializeTypeArguments()}")
                    val newV = it.call(v)
                    RecursiveGenerateView(returnType, newV)
                }
            } else {
                TextWithBorder("${it.name}: ${returnType.serializeTypeArguments()}")
                Box(modifier = rowBorderModifier.padding(start = 10.dp)) {
                    val newV = it.call(v)
                    RecursiveGenerateView(returnType, newV)
                }
            }
        }
    }
}

@Composable
internal fun RecursiveGenerateView(type: KType, value: Any?) {
    val c = type.jvmErasure
    if (!type.canBeViewed) {
        Text("cannot view type $type - contains a star projection or a passed generic type parameter")
    } else if (c.isEnum) {
        // enum
        TextWithBorder(
            modifier = textBorderModifier.padding(start = 10.dp), text = value?.let {
                buildEnumString(value, c)
            } ?: value.toString()
        )
    } else if (c.isSubclassOf(Collection::class)) {
        // TODO: can this be simplified further to a subclass of Iterable, since we only use the iterator?
        // collection: a list or a set or a similar collection
        GenerateCollectionView(type, value as Collection<*>)
    } else if (c.isSubclassOf(Map::class)) {
        // map
        GenerateMapView(type, value as Map<*, *>)
    } else if (c.javaPrimitiveType != null || c.isSubclassOf(String::class)) {
        // builtin
        TextWithBorder(
            modifier = textBorderModifier.padding(start = 10.dp), text = value.toString()
        )
    } else {
        // custom class
        GenerateCustomView(type, value, c)
    }
}

@Composable
fun EnumUpdateDropdownMenu(type: KType, value: Any?, c: KClass<*>, reset: Boolean, saveOption: (Any?) -> Unit = {}) =
    GenericDropdownMenu(
        c.java.enumConstants.toMutableList().apply {
            remove(value)
            addFirst(value)

            if (type.isMarkedNullable && value != null) {
                addLast(null)
            }
        }, value, false, reset, toString = { v ->
            // Display empty string in the text field of the selected option if the current value / option is null
            if (!type.isMarkedNullable) {
                v?.let {
                    buildEnumString(v, c)
                } ?: ""
            } else {
                buildEnumString(v, c)
            }
        }, saveOption = saveOption
    )

@OptIn(ExperimentalGridApi::class)
@Composable
internal fun GenerateCollectionUpdate(
    type: KType, v: Collection<*>, reset: Boolean, hasError: MutableState<Boolean>, updateValue: Collection<Any?>?
) {
    val elType = type.arguments.last().type

    elType?.let { t ->
        Grid(
            modifier = Modifier.border(width = 1.dp, color = Color.Black).padding(5.dp),

            config = {
                columnGap(10.dp)
                rowGap(10.dp)
                // Scale the column size to the content.
                column(GridTrackSize.Auto)
                column(GridTrackSize.Auto)
            }) {
            updateValue?.let {
                (v zip updateValue).forEachIndexed { i, (vEl, uEl) ->
                    vEl?.let {
                        Box(
                            // Align the resulting UI elements in the center of the grid cell
                            Modifier.gridItem(alignment = Alignment.Center)
                        ) {
                            // TODO: think about the possible scenarios for generatecollectionupdate
                            if (t.jvmErasure.isPrimitive || t.jvmErasure.isEnum) {
                                RecursiveGenerateUpdate(
                                    t, vEl, reset, hasError, updateValue = updateValue, updateKey = i
                                )
                            } else {
                                RecursiveGenerateUpdate(t, vEl, reset, hasError, updateValue = uEl)
                            }

//                        if (type.jvmErasure.isPrimitive || type.jvmErasure.isEnum) {
//                            // give save option -> this call will not recurse any further down the chain
//                            RecursiveGenerateUpdate(t, el, saveOption = {
//
//                            })
//                        } else if (type.jvmErasure.isSubclassOf(Collection::class)) {
//                            // give update collection if collection else give update map
//                            updateList?.let {
//                                RecursiveGenerateUpdate(t, el, updateList = updateList[i] as SnapshotStateList<Any?>)
//                            }
//                        } else {
//                            updateList?.let {
//                                RecursiveGenerateUpdate(t, el, updateMap = updateList[i] as SnapshotStateMap<String, Any?>)
//                            }
//                        }
                        }

                        if (i == v.size - 1) {
                            RemoveEntryButton(vEl)

                            HorizontalDivider(
                                modifier = Modifier.gridItem(columnSpan = 2), thickness = 1.dp
                            )

                            // Put the + button on a new row in the last column so it's aligned at the bottom of the list
                            Button(
                                modifier = Modifier.gridItem(column = -1, alignment = Alignment.BottomCenter),
                                onClick = {
                                    println("Adding new list entry")
                                }) {
                                Text("+")
                            }
                        } else {
                            RemoveEntryButton(vEl)

                            HorizontalDivider(
                                modifier = Modifier.gridItem(columnSpan = 2), thickness = 1.dp
                            )
                        }
                    }

                }
            } ?: v.forEachIndexed { i, el ->
                el?.let {
                    Box(
                        // Align the resulting UI elements in the center of the grid cell
                        Modifier.gridItem(alignment = Alignment.Center)
                    ) {
                        // TODO: think about the possible scenarios for generatecollectionupdate
                        RecursiveGenerateUpdate(t, el, reset, hasError)

//                        if (type.jvmErasure.isPrimitive || type.jvmErasure.isEnum) {
//                            // give save option -> this call will not recurse any further down the chain
//                            RecursiveGenerateUpdate(t, el, saveOption = {
//
//                            })
//                        } else if (type.jvmErasure.isSubclassOf(Collection::class)) {
//                            // give update collection if collection else give update map
//                            updateList?.let {
//                                RecursiveGenerateUpdate(t, el, updateList = updateList[i] as SnapshotStateList<Any?>)
//                            }
//                        } else {
//                            updateList?.let {
//                                RecursiveGenerateUpdate(t, el, updateMap = updateList[i] as SnapshotStateMap<String, Any?>)
//                            }
//                        }
                    }

                    if (i == v.size - 1) {
                        RemoveEntryButton(el)

                        HorizontalDivider(
                            modifier = Modifier.gridItem(columnSpan = 2), thickness = 1.dp
                        )

                        // Put the + button on a new row in the last column so it's aligned at the bottom of the list
                        Button(
                            modifier = Modifier.gridItem(column = -1, alignment = Alignment.BottomCenter), onClick = {
                                println("Adding new list entry")
                            }) {
                            Text("+")
                        }
                    } else {
                        RemoveEntryButton(el)

                        HorizontalDivider(
                            modifier = Modifier.gridItem(columnSpan = 2), thickness = 1.dp
                        )
                    }
                }
            }
        }
    }
}


// TODO: add updateMap support
@OptIn(ExperimentalGridApi::class)
@Composable
internal fun GenerateMapUpdate(
    type: KType, v: Map<*, *>, reset: Boolean, hasError: MutableState<Boolean>, updateValue: ArgumentMap?
) {
    // Two possible ways: list all entries row by row, with the key and value in a single row.
    // Or: list all keys in a column row by row and list all values in a column row by row. This makes sure that all the values start at the same X position on the screen.

    Grid(
        modifier = Modifier.border(width = 1.dp, color = Color.Yellow).padding(5.dp), config = {
            columnGap(10.dp)
            rowGap(10.dp)

            column(GridTrackSize.Auto)
            column(GridTrackSize.Auto)
            column(GridTrackSize.Auto)
        }) {
        val entryTypes = type.arguments.takeLast(2)
        val keyType = entryTypes[0].type
        val valueType = entryTypes[1].type
        updateValue?.let {
            (v.entries zip updateValue.entries).forEachIndexed { i, (vEntry, uEntry) ->
                Box(
                    Modifier.gridItem(alignment = Alignment.Center)
                ) {
                    keyType?.let { t ->
                        vEntry.key?.let { k ->
                            // Decision: do not allow changing keys directly. Not even the content of custom types.
                            // Because it is impossible to change keys in-place for a map, and that is what we would need right now.
                            RecursiveGenerateView(t, k)
                        } ?: TextWithBorder("Cannot update empty key $i")
                    } ?: TextWithBorder("Key type is a star projection")
                }

                Box(
                    Modifier.gridItem(alignment = Alignment.Center)
                ) {
                    valueType?.let { vT ->
                        vEntry.value?.let { nnValue ->
                            if (vT.jvmErasure.isPrimitive || vT.jvmErasure.isEnum) {
                                RecursiveGenerateUpdate(
                                    vT, nnValue, reset, hasError, updateValue = updateValue, updateKey = uEntry.key
                                )
                            } else {
                                RecursiveGenerateUpdate(vT, nnValue, reset, hasError, updateValue = uEntry.value)
                            }


                            // TODO: impossible to update the updateMap from here with the correct values
//                        (updateMap[key]!! as MutableMap<String, Any?>).values.onEachIndexed { idx, v ->
//                            if (i == idx && v is MutableMap<*, *>) {
//                                v[BUILTIN] = passedValue
//                            }
//                        }
//                        { idx, v ->
//                            if (i == idx) {
//                                "Hello"
//                            } else {
//                                v
//                            }
//                        }
                            // updateMap[key] -> has to be a map
                            // updateMap[key].values[i] = newSelectedOption
                        } // ?: TextWithBorder("Cannot update empty value $i")
                    } ?: TextWithBorder("Value type is a star projection")
                }

                if (i == v.entries.size - 1) {
                    RemoveEntryButton(vEntry)

                    HorizontalDivider(
                        modifier = Modifier.gridItem(columnSpan = 3), thickness = 1.dp
                    )

                    Button(
                        modifier = Modifier.gridItem(column = -1, alignment = Alignment.BottomCenter), onClick = {
                            println("Adding new entry")
                        }) {
                        Text("+")
                    }
                } else {
                    RemoveEntryButton(vEntry)

                    HorizontalDivider(
                        modifier = Modifier.gridItem(columnSpan = 3), thickness = 1.dp
                    )
                }
            }
        }
    }
}

@Composable
internal fun GenerateCustomUpdate(
    type: KType, v: Any?, c: KClass<*>, reset: Boolean, hasError: MutableState<Boolean>, updateValue: ArgumentMap?
) {
    FlowColumn(
        modifier = columnBorderModifier, verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        c.primaryConstructor?.let { con ->
            if (con.visibility != KVisibility.PUBLIC) {
                TextWithBorder("${c.qualifiedName} has no public constructor; cannot update")
                return@let
            }

            val params = con.valueParameters.associateBy { it.name }

            c.declaredMemberProperties.filter { p ->
                params.containsKey(p.name)
            }.ifEmpty {
                TextWithBorder("${c.qualifiedName} has no val/var constructor parameters; cannot update")
                emptyList()
            }.forEach { p ->
                val returnType = p.returnType.actualType(type)

                if (returnType.jvmErasure.isPrimitive) {
                    // Show primitive values inline
                    FlowRow(
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "${p.name}: ${returnType.serializeTypeArguments()}")
                        val newV = p.call(v)

                        // This next call will be to GeneratePrimitiveUpdate, which will do updateValue[updateKey] = ...
                        RecursiveGenerateUpdate(
                            returnType, newV, reset, hasError, updateValue = updateValue, updateKey = p.name
                        )
                    }
                } else {
                    Text(
                        text = "${p.name}: ${returnType.serializeTypeArguments()}",
                    )
                    FlowRow(
                        modifier = Modifier.padding(start = 10.dp), itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        val newV = p.call(v)
                        if (returnType.jvmErasure.isEnum) {
                            RecursiveGenerateUpdate(
                                returnType, newV, reset, hasError, updateValue = updateValue, updateKey = p.name
                            )
                        } else {
                            RecursiveGenerateUpdate(
                                returnType, newV, reset, hasError, updateValue = updateValue?.get(p.name)
                            )
                        }
                    }
                }
            }
        } ?: TextWithBorder("${c.qualifiedName} has no constructor; cannot update")


        /*
        c.declaredMemberProperties.forEach {
            val returnType = run {
                // KType.jvmErasure returns class kotlin.Any if it is called on a type parameter. Therefore, get the actual runtime type of the type parameter from the container KType and use that instead.
                if (it.returnType.classifier is KTypeParameter) {
                    val param = it.returnType.classifier as KTypeParameter
                    val i = c.typeParameters.indexOf(param)
                    if (i > -1 && i < type.arguments.size) {
                        return@run type.arguments[i].type
                            ?: it.returnType // If it is a star projection, it will display Any using its original return type
                    }
                }

                it.returnType
            }

            if (returnType.jvmErasure.javaPrimitiveType != null || returnType.jvmErasure.isSubclassOf(String::class)) {
                // Show primitive values inline
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "${it.name}: ${returnType.serializeTypeArguments()}")
                    val newV = it.call(v)
                    println("${it.name}=$newV")
                    newV?.let { nnV ->
                        RecursiveGenerateUpdate(returnType, nnV)
                    }
                }
            } else {
                Text(
                    text = "${it.name}: ${returnType.serializeTypeArguments()}",
                )
                FlowRow(
                    modifier = Modifier.padding(start = 10.dp), itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    val newV = it.call(v)
                    println("${it.name}=$newV")
                    newV?.let { nnV ->
                        RecursiveGenerateUpdate(returnType, nnV)
                    }
                }
            }
        }
         */
    }
}

fun getInputTransformation(
    c: KClass<*>,
    nullable: Boolean,
    showNotification: MutableState<Boolean>,
    hasError: MutableState<Boolean>,
    saveOption: (Any?) -> Unit
): InputTransformation? {
    fun <T : Number> make(f: String.() -> T?) =
        makeNumberInputTransformation(f, nullable, showNotification, hasError, saveOption)

    return when (c.javaPrimitiveType) {
        Char::class.java -> {
            InputTransformation.maxLength(1)
        }

        Byte::class.java -> {
            make(String::toByteOrNull)
        }

        Short::class.java -> {
            make(String::toShortOrNull)
        }

        Int::class.java -> {
            make(String::toIntOrNull)
        }

        Float::class.java -> {
            make(String::toFloatOrNull)
        }

        Long::class.java -> {
            make(String::toLongOrNull)
        }

        Double::class.java -> {
            make(String::toDoubleOrNull)
        }

        else -> {
            if (c.isSubclassOf(String::class)) {
                InputTransformation.byValue { _, proposed ->
                    saveOption(proposed.toString())
                    proposed
                }
            } else {
                null
            }
        }
    }
}

@Composable
internal fun GeneratePrimitiveUpdate(
    type: KType, value: Any?, c: KClass<*>, reset: Boolean, hasError: MutableState<Boolean>, saveOption: (Any?) -> Unit
) {
    if (c.javaPrimitiveType == Boolean::class.java) {
        GenericDropdownMenu(
            when (value) {
                true -> listOf(true, false, null)
                false -> listOf(false, true, null)
                null -> listOf(null, true, false)
                else -> listOf()
            }, value, true, reset, toString = { v ->
                if (!type.isMarkedNullable) {
                    v?.toString() ?: ""
                } else {
                    v.toString()
                }
            }, saveOption
        )
    } else {
        val focusRequester = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current

        val showNotification = remember { mutableStateOf(false) }

        val textFieldState = rememberTextFieldState(value?.toString() ?: "")

        LaunchedEffect(value, reset) {
            textFieldState.setTextAndPlaceCursorAtEnd(value?.toString() ?: "")
        }

        OutlinedTextField(
            inputTransformation = getInputTransformation(
                c, type.isMarkedNullable, showNotification, hasError, saveOption
            ), state = textFieldState, modifier = Modifier.padding(start = 10.dp).focusRequester(focusRequester)
                // Grab key event before it is handled by the Window onKeyEvent, to remove focus from this text field before closing the window.
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
                        // Remove the focus of the current textfield.
                        focusManager.clearFocus()
                        true
                    } else {
                        false
                    }
                })

        if (showNotification.value) {
            // Display notification to user if their input failed to be parsed into the correct primitive type (used for Number parsing)
            Text("ERROR")
        }
    }
}

@Composable
internal fun RecursiveGenerateUpdate(
    type: KType,
    value: Any?,
    reset: Boolean,
    hasError: MutableState<Boolean>,
    updateValue: Any? = null,
    updateKey: Any? = BUILTIN,
) {
    if (updateValue == null) {
        println("$type -> $updateValue")
    }

    val c = type.jvmErasure
    if (!type.canBeCreated) {
        Text("cannot update values of type $type - no constructor available or it contains types that cannot be created (star projections, passed generic type parameters)")
    } else if (c.isEnum) {
        // enum
        when (updateValue) {
            is MutableMap<*, *> -> {
                EnumUpdateDropdownMenu(type, value, c, reset) {
                    (updateValue as MutableArgumentMap)[updateKey] = it
                }
            }
            // TODO: differentiate between set and list in updating, also in generating their update interface since sets cannot have multiple of the same elements -> show an error if such an element already exists?
            is MutableSet<*> if updateKey is Int -> {
                EnumUpdateDropdownMenu(type, value, c, reset) {
                    val updater = updateValue as MutableSet<Any?>
                    val el = updater.elementAt(updateKey)
                    updater.remove(el)
                    updater.add(it)
                }
            }

            is MutableList<*> if updateKey is Int -> {
                EnumUpdateDropdownMenu(type, value, c, reset) {
                    (updateValue as MutableList<Any?>)[updateKey] = it
                }
            }

            else -> {
                Text("enum updateValue = $updateValue")
            }
        }
    } else if (c.javaPrimitiveType != null || c.isSubclassOf(String::class)) {
        when (updateValue) {
            is MutableMap<*, *> -> {
                GeneratePrimitiveUpdate(type, value, c, reset, hasError) {
                    (updateValue as MutableArgumentMap)[updateKey] = it
                }
            }
            // TODO: differentiate between set and list in updating, also in generating their update interface since sets cannot have multiple of the same elements -> show an error if such an element already exists?
            is MutableSet<*> if updateKey is Int -> {
                GeneratePrimitiveUpdate(type, value, c, reset, hasError) {
                    val updater = updateValue as MutableSet<Any?>
                    val el = updater.elementAt(updateKey)
                    updater.remove(el)
                    updater.add(it)
                }
            }

            is MutableList<*> if updateKey is Int -> {
                GeneratePrimitiveUpdate(type, value, c, reset, hasError) {
                    (updateValue as MutableList<Any?>)[updateKey] = it
                }
            }

            else -> {
                Text("primitive updateValue = $updateValue")
            }
        }
    } else if (c.isSubclassOf(Collection::class)) {
        // TODO: DONE - can this be simplified further to a subclass of Iterable, since we only use the iterator?
        // No, since we use value.size in the update function to show the list entry button; could be if we changed the forEachIndexed to a hasNext and next implementation and keeping the index ourselves, but that is not required right now.
        // collection: a list or a set or a similar collection

        when (updateValue) {
            is MutableMap<*, *> -> {
                GenerateCollectionUpdate(
                    type, value as Collection<*>, reset, hasError, updateValue[updateKey] as? Collection<Any?>
                )
            }

            is MutableCollection<*> -> {
                GenerateCollectionUpdate(
                    type, value as Collection<*>, reset, hasError, updateValue as? Collection<Any?>
                )
            }

            else -> {
                Text("collection updateValue = $updateValue")
            }
        }
    } else if (c.isSubclassOf(Map::class)) {
        // map
        if (updateValue is MutableMap<*, *>) {
            val v = updateValue as? ArgumentMap
            v?.let {
                if (updateKey == BUILTIN && v.containsKey(updateKey)) {
                    // this means we are a top-level map and must extract the correct map from updateValue
                    GenerateMapUpdate(type, value as Map<*, *>, reset, hasError, v[updateKey] as? ArgumentMap)
                } else {
                    GenerateMapUpdate(type, value as Map<*, *>, reset, hasError, v)
                }
            } ?: GenerateMapUpdate(type, value as Map<*, *>, reset, hasError, v)
        } else {
            Text("map updateValue = $updateValue")
        }
    } else {
        if (updateValue is MutableMap<*, *>) {
            GenerateCustomUpdate(type, value, c, reset, hasError, updateValue as? ArgumentMap)
        } else {
            Text("custom updateValue = $updateValue")
        }
    }
}

@Composable
fun GenerateUI(task: Task<*>, taskScope: TaskScope, uiTaskValues: SnapshotStateMap<TaskId, Any?>) {
    val value = uiTaskValues[task.id]

    // Prevent the name and type of the task to start wrapping by measuring the text length and making sure the Text element
    // is at least wide enough to display the text without wrapping.
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val taskText = remember { "(${task.id}) ${task.name}: ${task.type.serializeTypeArguments()}" }
    val textWidth = remember(taskText, density) {
        with(density) { textMeasurer.measure(taskText).size.width.toDp() }
    }

    // Align the task UI as a vertical column of elements.
    FlowColumn(modifier = columnBorderModifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (task.uiKind == UIKind.Update) {
            val updateMap = remember(value) {
                println("(${task.id}) Update map generating for type: ${task.type} and value: $value")
                val map = task.type.generateArgs(value) as Option<MutableArgumentMap>
                println(map)
                if (map is Some) {
                    map.value
                } else {
                    null
                }
            }

            var currentMapCorrect by remember(updateMap) {
                println("(${task.id}) ${task.type}: Resetting current map correct")
                mutableStateOf(false)
            }

            // Reset all text fields when a new ui task value is available.
            // This removes all local changes made at that moment.
            var reset by remember(value) {
                mutableStateOf(true)
            }

            val hasError = remember(value) {
                mutableStateOf(false)
            }

            // Align the task UI and the save button in a row.
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = rowBorderModifier,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TextWithBorder(modifier = Modifier.width(textWidth), text = taskText)
                if (task.uiKind == UIKind.Update) {
                    Button(onClick = {
                        println("saving ${task.type}")

                        with(taskScope) {
                            (update(task.writeSDS) {
                                task.createInstance(updateMap?.toMap())
                            } step ifStable {
                                currentMapCorrect = it is Some
                                if (currentMapCorrect) {
                                    println("Updated ${task.writeSDS} to $it")
                                }
                                pure(Unit)
                            }).start(scope)
                        }

//                val map = task.map.toMap()
//                val valid = try {
//                    task.createInstance(map)
//                    true
//                } catch (e: Exception) {
//                    false
//                }
//                if (valid) {
//                    taskScope.update(task.writeSDS) { v ->
//                        // TODO: Kotlin loses the information about CapturedType(*) when checking for its nullability; so we should somehow check beforehand whether the call to createInstance will fail or not. Possibility: use try catch while creating an instance. If there is no error, it succeeded, so create and start the update task. If there was an error, do not create the update task. Keep in mind that it is always possible to press this button, so it should probably be smart to use a mutex for reading the values of the task map. Or copy the current state of the map into another map which can be safely used in the create instance.
//                        task.createInstance(map)
//                    }
//                } else {
//                    // display notification to the user
//                }
//
                    }, enabled = !hasError.value && (currentMapCorrect || run {
                        (task.createInstance(updateMap?.toMap()) is Some).also {
                            currentMapCorrect = it
                        }
                    })) {
                        Text(text = "Save")
                    }
                }
            }
            RecursiveGenerateUpdate(task.type, value, reset, hasError, updateMap)
            if (reset) reset = false
        } else {
            TextWithBorder(modifier = Modifier.width(textWidth), text = taskText)
            RecursiveGenerateView(task.type, value)
        }
    }
}

@Composable
fun DrawChildren(children: Set<Task<*>>, taskScope: TaskScope, isTopLevel: Boolean) {
    if (children.isNotEmpty()) {
        if (children.size > 1) {
//            Grid(
//                config = {
//                    column(GridTrackSize.MaxContent)
//                    rowGap(10.dp)
//                },
//                modifier = if (!isTopLevel) {
//                    Modifier.border(width = 1.dp, color = Color.Blue).padding(5.dp)
//                } else Modifier
//            ) {
//                children.forEachIndexed { i, task ->
//                    TraverseAndGenerateUI(task, taskScope, false)
//                    if (i < children.size - 1) HorizontalDivider(thickness = 1.dp)
//                }
//            }
            FlowColumn(
                modifier = if (!isTopLevel) {
                    Modifier.border(width = 1.dp, color = Color.Blue).padding(5.dp).width(IntrinsicSize.Min)
                } else Modifier.width(IntrinsicSize.Min), verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                children.forEachIndexed { i, task ->
                    TraverseAndGenerateUI(task, taskScope, false)
                    if (i < children.size - 1) HorizontalDivider(thickness = 1.dp)
                }
            }
        } else {
            FlowColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                children.forEachIndexed { i, task ->
                    TraverseAndGenerateUI(task, taskScope, isTopLevel)
                    if (i < children.size - 1) HorizontalDivider(thickness = 1.dp)
                }
            }

        }
    }
}

// Could be done as a property in the task itself that would be set at task creation, since its children are known at task creation.
// However, whenever a child step does its step, it may change to being a UI task, and the parent task (if it exists) would not know about this change.
// It would be difficult to implement that properly so every task can let its parent know if its hasUIChildren variable has changed.
// That is why we allow the performance penalty from checking this recursive function every time a step is drawn.
fun hasUIChildren(task: Task<*>): Boolean {
    return task.uiKind != null || task.children.any { hasUIChildren(it) }
}

// isTopLevel is used to only draw a border around a step or another combinator element with multiple children if it is not a top level combinator.
// because if it is, it will already have a border from the task box itself.
@Composable
fun TraverseAndGenerateUI(task: Task<*>, taskScope: TaskScope, isTopLevel: Boolean) {
    if (task.uiKind != null) {
        GenerateUI(task, taskScope, taskScope.systemTasks.uiTaskValues)
    } else {
        if (task.kind == TaskKind.Step) {
            FlowColumn(
                modifier = if (!isTopLevel) {
                    Modifier.border(width = 1.dp, color = Color.Black).padding(5.dp)
                } else Modifier
            ) {
                if (hasUIChildren(task)) DrawChildren(task.children, taskScope, false)
                // If there are no children to be drawn, at least draw the name of the task so the continue button still has something attached to it
                else Text(task.name)
                FlowRow {
                    task.continuationActionResults.forEach { (action, newTask) ->
                        Button(
                            onClick = {
                                task.sendEvent(User.Action(action))
                            }, enabled = newTask != null
                        ) {
                            Text(action.toString())
                        }
                    }
                }
            }
        } else {
            DrawChildren(task.children, taskScope, isTopLevel)
        }
    }
}

