package o

import java.io.File

class CodeGenerationException(message: String, val line: Int, val column: Int) : Exception(message)

/** Emits Jasmin for a semantically valid AST; assembly is a separate pipeline stage. */
class CodeGenerator {
    fun generate(program: Program, sourceName: String = "program.o"): Map<String, String> {
        val model = SemanticAnalyzer().analyze(program).requireSuccess().model
        return program.classes.associate { declaration ->
            val symbol = model.classes.getValue(declaration.name)
            JvmNames.internalName(declaration.name) to ClassEmitter(symbol, model, sourceName).generate()
        }
    }

    private class ClassEmitter(
        private val owner: ClassSymbol,
        private val model: SemanticModel,
        sourceName: String
    ) {
        private val declaration = owner.declaration!!
        private val name = JvmNames.internalName(owner.name)
        private val source = File(sourceName).name.replace(Regex("[^\\p{L}\\p{N}_.-]"), "_").let {
            val base = it.ifEmpty { "program.o" }
            val withExtension = if ('.' in base) base else "$base.o"
            if (withExtension.first().isLetter() || withExtension.first() == '_') withExtension else "_$withExtension"
        }

        fun generate(): String = buildString {
            appendLine(".source $source")
            appendLine(".class public $name")
            appendLine(".super ${JvmNames.internalName(owner.baseName ?: "AnyRef")}")
            appendLine()
            for (field in owner.fields.values) {
                appendLine(".field public \"${field.declaration.name}\" ${JvmNames.descriptor(field.type!!)}")
            }
            appendLine()
            append(initializer())
            for (symbol in owner.constructors) append(constructor(symbol))
            for (symbol in owner.methods) {
                if (symbol.declaration?.body != null) append(method(symbol))
            }
            append(bridges())
        }

        private fun initializer(): String {
            val builder = MethodBuilder(2)
            val body = BodyEmitter(builder, emptyList())
            builder.line(declaration)
            builder.emit("aload_0", 1)
            val base = model.classes.getValue(owner.baseName ?: "AnyRef")
            if (base.constructors.any { it.parameters.isEmpty() }) {
                builder.emit("invokespecial ${JvmNames.internalName(base.name)}/<init>()V", -1)
            } else {
                // O has no super(args). A parameter-only base contributes its
                // initialized fields, while its parameterized bodies are not run.
                builder.emit("aload_1", 1)
                builder.emit("invokespecial ${JvmNames.internalName(base.name)}/<init>(L${JvmNames.INIT_MARKER};)V", -2)
            }
            for (field in owner.fields.values) {
                builder.line(field.declaration)
                builder.emit("aload_0", 1)
                body.expression(field.declaration.init)
                builder.emit("putfield $name/${field.declaration.name} ${JvmNames.descriptor(field.type!!)}", -2)
            }
            builder.terminate("return", 0)
            return builder.render("protected <init>(L${JvmNames.INIT_MARKER};)V")
        }

        private fun constructor(symbol: ConstructorSymbol): String {
            val markers = constructorMarkers(owner, symbol.parameters)
            val builder = MethodBuilder(1 + symbol.parameters.size + markers)
            val body = BodyEmitter(builder, symbol.declaration?.params.orEmpty())
            builder.line(symbol.declaration ?: declaration)
            builder.emit("aload_0", 1)
            builder.emit("aconst_null", 1)
            builder.emit("invokespecial $name/<init>(L${JvmNames.INIT_MARKER};)V", -2)
            body.statements(symbol.declaration?.body.orEmpty())
            if (builder.reachable) builder.terminate("return", 0)
            return builder.render("public <init>" + JvmNames.constructorDescriptor(symbol.parameters, markers))
        }

        private fun method(symbol: MethodSymbol): String {
            val method = symbol.declaration!!
            val builder = MethodBuilder(symbol.parameters.size + 1)
            val body = BodyEmitter(builder, method.params)
            builder.line(method)
            when (val implementation = method.body!!) {
                is MethodBody.Arrow -> {
                    body.expression(implementation.expr)
                    builder.terminate(if (symbol.returnType == OType.VOID) "return" else "areturn",
                        if (symbol.returnType == OType.VOID) 0 else -1)
                }
                is MethodBody.Block -> {
                    body.statements(implementation.statements)
                    if (builder.reachable) {
                        if (symbol.returnType == OType.VOID) builder.terminate("return", 0)
                        else builder.throwFallthrough()
                    }
                }
            }
            return builder.render("public " + JvmNames.methodName(symbol.name, symbol.parameters) +
                JvmNames.methodDescriptor(symbol.parameters, symbol.returnType))
        }

        /** JVM method descriptors include return types, unlike O override signatures. */
        private fun bridges(): String = buildString {
            val emitted = mutableSetOf<String>()
            for (method in owner.methods.filter { it.declaration?.body != null }) {
                var ancestor = owner.baseName?.let(model.classes::get)
                while (ancestor != null) {
                    for (inherited in ancestor.methods.filter { it.name == method.name && it.parameters == method.parameters }) {
                        val bridgeDescriptor = JvmNames.methodDescriptor(inherited.parameters, inherited.returnType)
                        val actualDescriptor = JvmNames.methodDescriptor(method.parameters, method.returnType)
                        val methodName = JvmNames.methodName(method.name, method.parameters)
                        if (bridgeDescriptor == actualDescriptor || !emitted.add(methodName + bridgeDescriptor)) continue
                        val builder = MethodBuilder(1 + method.parameters.size)
                        builder.line(method.declaration!!)
                        builder.emit("aload_0", 1)
                        method.parameters.indices.forEach { builder.emit("aload ${it + 1}", 1) }
                        builder.emit("invokevirtual $name/$methodName$actualDescriptor", -method.parameters.size)
                        builder.terminate("areturn", -1)
                        append(builder.render("public $methodName$bridgeDescriptor"))
                    }
                    ancestor = ancestor.baseName?.let(model.classes::get)
                }
            }
        }

        private fun constructorMarkers(klass: ClassSymbol, parameters: List<OType>): Int {
            if (klass.declaration == null) return 0
            val erased = parameters.map(JvmNames::descriptor)
            return klass.constructors.filter { it.parameters.map(JvmNames::descriptor) == erased }
                .indexOfFirst { it.parameters == parameters }.coerceAtLeast(0)
        }

        private inner class BodyEmitter(private val code: MethodBuilder, params: List<Param>) {
            private val scopes = mutableListOf<MutableMap<String, Int>>(linkedMapOf())

            init {
                params.forEachIndexed { index, param -> scopes.first()[param.name] = index + 1 }
            }

            private fun local(name: String): Int? = scopes.asReversed().firstNotNullOfOrNull { it[name] }

            fun statements(statements: List<Statement>, nested: Boolean = false) {
                if (nested) scopes.add(linkedMapOf())
                for (statement in statements) {
                    if (!code.reachable) break
                    code.line(statement)
                    when (statement) {
                        is VarDecl -> {
                            expression(statement.init)
                            val slot = code.allocateLocal()
                            code.emit("astore $slot", -1)
                            scopes.last()[statement.name] = slot
                        }
                        is Assignment -> {
                            val slot = local(statement.name)
                            if (slot != null) {
                                expression(statement.value)
                                code.emit("astore $slot", -1)
                            } else {
                                val field = findField(statement.name, statement)
                                code.emit("aload_0", 1)
                                expression(statement.value)
                                code.emit("putfield ${JvmNames.internalName(field.owner.name)}/${statement.name} ${JvmNames.descriptor(field.type!!)}", -2)
                            }
                        }
                        is Return -> {
                            statement.value?.let(::expression)
                            code.terminate(if (statement.value == null) "return" else "areturn", if (statement.value == null) 0 else -1)
                        }
                        is ExprStatement -> {
                            expression(statement.expr)
                            if (model.typeOf(statement.expr) != OType.VOID) code.emit("pop", -1)
                        }
                        is If -> {
                            val otherwise = code.newLabel()
                            val end = code.newLabel()
                            condition(statement.condition)
                            code.branch("ifeq", otherwise, -1)
                            statements(statement.thenBody, nested = true)
                            if (code.reachable) code.jump(end)
                            code.label(otherwise)
                            statements(statement.elseBody.orEmpty(), nested = true)
                            code.label(end)
                        }
                        is While -> {
                            val start = code.newLabel()
                            val end = code.newLabel()
                            code.label(start)
                            condition(statement.condition)
                            code.branch("ifeq", end, -1)
                            statements(statement.body, nested = true)
                            if (code.reachable) code.jump(start)
                            code.label(end)
                        }
                    }
                }
                if (nested) scopes.removeAt(scopes.lastIndex)
            }

            private fun condition(expr: Expr) {
                expression(expr)
                code.emit("getfield o/runtime/OBoolean/value Z", 0)
            }

            fun expression(expr: Expr) {
                code.line(expr)
                val field = model.fieldAccess(expr)
                val method = model.methodCall(expr)
                val constructor = (expr as? Call)?.let(model::constructorCall)
                when {
                    field != null -> field(expr, field)
                    method != null -> invocation(expr, method)
                    constructor != null -> {
                        val target = JvmNames.internalName(constructor.type)
                        code.emit("new $target", 1)
                        code.emit("dup", 1)
                        (expr as Call).args.forEach(::expression)
                        val klass = model.classes.getValue(constructor.type.name)
                        val markers = constructorMarkers(klass, constructor.symbol.parameters)
                        repeat(markers) { code.emit("aconst_null", 1) }
                        code.emit("invokespecial $target/<init>" +
                            JvmNames.constructorDescriptor(constructor.symbol.parameters, markers),
                            -1 - constructor.symbol.parameters.size - markers)
                    }
                    expr is IntLit -> {
                        code.emit("new o/runtime/OInteger", 1)
                        code.emit("dup", 1)
                        code.integer(expr.value)
                        code.emit("invokespecial o/runtime/OInteger/<init>(I)V", -2)
                    }
                    expr is RealLit -> {
                        code.emit("new o/runtime/OReal", 1)
                        code.emit("dup", 1)
                        // Bit-pattern loading preserves subnormals, signed zero,
                        // and non-finite values without assembler decimal quirks.
                        code.emit("ldc2_w ${expr.value.toRawBits()}L", 2)
                        code.emit("invokestatic java/lang/Double/longBitsToDouble(J)D", 0)
                        code.emit("invokespecial o/runtime/OReal/<init>(D)V", -3)
                    }
                    expr is BoolLit -> {
                        code.emit("new o/runtime/OBoolean", 1)
                        code.emit("dup", 1)
                        code.integer(if (expr.value) 1 else 0)
                        code.emit("invokespecial o/runtime/OBoolean/<init>(Z)V", -2)
                    }
                    expr is This -> code.emit("aload_0", 1)
                    expr is Name -> {
                        val slot = local(expr.type.name) ?: fail(expr, "Unresolved local '${expr.type.name}' during code generation")
                        code.emit("aload $slot", 1)
                    }
                    else -> fail(expr, "Missing semantic binding for expression")
                }
            }

            private fun invocation(expr: Expr, resolved: ResolvedMethod) {
                val callee = (expr as? Call)?.callee ?: expr
                val target = (callee as? MemberAccess)?.target
                if (target == null) code.emit("aload_0", 1) else expression(target)
                val arguments = (expr as? Call)?.args.orEmpty()
                arguments.forEach(::expression)
                val symbol = resolved.symbol
                val methodName = if (model.classes.getValue(resolved.owner).declaration == null) symbol.name
                    else JvmNames.methodName(symbol.name, symbol.parameters)
                code.emit("invokevirtual ${JvmNames.internalName(resolved.owner)}/$methodName" +
                    JvmNames.methodDescriptor(symbol.parameters, symbol.returnType),
                    -1 - arguments.size + if (symbol.returnType == OType.VOID) 0 else 1)
                if (symbol.returnType != OType.VOID && JvmNames.descriptor(symbol.returnType) != JvmNames.descriptor(resolved.returnType)) {
                    code.emit("checkcast ${JvmNames.internalName(resolved.returnType)}", 0)
                }
            }

            private fun field(expr: Expr, resolved: ResolvedField) {
                val target = (expr as? MemberAccess)?.target
                if (resolved.isStatic) {
                    if (target != null && !(target is Name && model.isClassReference(target))) {
                        expression(target)
                        code.emit("pop", -1)
                    }
                    code.emit("getstatic ${JvmNames.internalName(resolved.owner)}/${resolved.name} ${JvmNames.descriptor(resolved.type)}", 1)
                } else {
                    if (target == null) code.emit("aload_0", 1) else expression(target)
                    code.emit("getfield ${JvmNames.internalName(resolved.owner)}/${resolved.name} ${JvmNames.descriptor(resolved.type)}", 0)
                }
            }

            private fun findField(name: String, at: Node): FieldSymbol {
                var current: ClassSymbol? = owner
                while (current != null) {
                    current.fields[name]?.let { return it }
                    current = current.baseName?.let(model.classes::get)
                }
                fail(at, "Unresolved assignment target '$name'")
            }
        }

        private fun fail(node: Node, message: String): Nothing = throw CodeGenerationException(message, node.line, node.column)
    }

    /** Tracks stack heights at control-flow joins rather than using arbitrary limits. */
    private class MethodBuilder(initialLocals: Int) {
        private val instructions = mutableListOf<String>()
        private val targets = mutableMapOf<String, Int>()
        private var stack = 0
        private var maxStack = 0
        private var locals = initialLocals
        private var nextLabel = 0
        var reachable = true
            private set

        fun allocateLocal(): Int = locals++
        fun newLabel(): String = "L${nextLabel++}"

        fun line(node: Node) {
            if (node.line > 0) instructions += "    .line ${node.line}"
        }

        fun emit(instruction: String, delta: Int) {
            check(reachable) { "Cannot emit an instruction on an unreachable path" }
            stack += delta
            check(stack >= 0) { "Operand-stack underflow at $instruction" }
            maxStack = maxOf(maxStack, stack)
            instructions += "    $instruction"
        }

        fun integer(value: Int) = emit(when {
            value == -1 -> "iconst_m1"
            value in 0..5 -> "iconst_$value"
            value in -128..127 -> "bipush $value"
            value in -32768..32767 -> "sipush $value"
            else -> "ldc $value"
        }, 1)

        fun branch(instruction: String, label: String, delta: Int) {
            emit("$instruction $label", delta)
            target(label)
        }

        fun jump(label: String) {
            emit("goto $label", 0)
            target(label)
            reachable = false
        }

        private fun target(label: String) {
            val existing = targets.putIfAbsent(label, stack)
            check(existing == null || existing == stack) { "Incompatible stack heights for $label" }
        }

        fun label(label: String) {
            if (reachable) target(label)
            targets[label]?.let {
                stack = it
                reachable = true
            }
            instructions += "$label:"
        }

        fun terminate(instruction: String, delta: Int) {
            emit(instruction, delta)
            check(stack == 0) { "Operand stack is not empty at $instruction" }
            reachable = false
        }

        fun throwFallthrough() {
            emit("new java/lang/IllegalStateException", 1)
            emit("dup", 1)
            emit("ldc \"Unreachable O method fallthrough\"", 1)
            emit("invokespecial java/lang/IllegalStateException/<init>(Ljava/lang/String;)V", -2)
            terminate("athrow", -1)
        }

        fun render(signature: String): String = buildString {
            appendLine(".method $signature")
            appendLine("    .limit stack $maxStack")
            appendLine("    .limit locals $locals")
            instructions.forEach(::appendLine)
            appendLine(".end method")
            appendLine()
        }
    }
}
