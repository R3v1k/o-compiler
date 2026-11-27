package o

/** The JVM representation is boxed: every O value occupies one reference slot. */
object JvmNames {
    const val INIT_MARKER = "o/runtime/OInit"

    private val library = mapOf(
        "Class" to "OClass", "AnyValue" to "OAnyValue", "AnyRef" to "OAnyRef",
        "Integer" to "OInteger", "Real" to "OReal", "Boolean" to "OBoolean",
        "Array" to "OArray", "List" to "OList", "<element>" to "OClass"
    )

    fun internalName(name: String): String =
        library[name]?.let { "o/runtime/$it" } ?: "o/generated/$name"

    fun internalName(type: OType): String = internalName(type.name)

    fun descriptor(type: OType): String = if (type == OType.VOID) "V" else "L${internalName(type)};"

    fun methodDescriptor(parameters: List<OType>, result: OType): String =
        parameters.joinToString("", "(", ")") { descriptor(it) } + descriptor(result)

    /**
     * Generic types are invariant in O, so overloads may differ only in their
     * arguments while erasing to the same JVM class. The lexer excludes `$`,
     * making this injective encoding disjoint from source method identifiers.
     */
    fun methodName(name: String, parameters: List<OType>): String = when {
        // Object declares these zero-argument monitor methods final.
        parameters.isEmpty() && name in setOf("wait", "notify", "notifyAll") -> name + "$"
        parameters.any { it.arguments.isNotEmpty() } -> name + "$" + parameters.joinToString("$") { encode(it) }
        else -> name
    }

    private fun encode(type: OType): String =
        "${type.name.length}_${type.name}_${type.arguments.size}" + type.arguments.joinToString("") { "$" + encode(it) }

    /** Trailing marker references disambiguate source constructors after erasure. */
    fun constructorDescriptor(parameters: List<OType>, markerCount: Int = 0): String {
        require(markerCount >= 0)
        return "(" + parameters.joinToString("") { descriptor(it) } +
            "L$INIT_MARKER;".repeat(markerCount) + ")V"
    }
}
