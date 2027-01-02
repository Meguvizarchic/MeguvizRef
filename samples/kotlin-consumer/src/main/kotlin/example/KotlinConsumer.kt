// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package example

import io.github.jichuo1.meguviz.ref.api.query.QuerySpec
import io.github.jichuo1.meguviz.ref.scope.CodeScope
import java.nio.file.Files
import java.nio.file.Path

class ArgumentProbe {
    fun echo(value: Any?): Any? = value
}

fun main() {
    var tests = 0
    fun verify(condition: Boolean) {
        check(condition)
        tests++
    }
    verify(Runtime.version().feature() == 17)
    CodeScope.open(String::class.java.classLoader).use { scope ->
        // Int::class.java is the primitive int class; call(...) is the varargs form of invoke(receiver, arrayOf(...)).
        val plan = scope.bindMethod(QuerySpec.method(String::class.java, "substring", Int::class.java))
        verify(plan.call("Meguviz", 4) == "viz")
        val length = scope.bindMethod(QuerySpec.method(String::class.java, "length"))
        verify(length.call0("Meguviz") == 7)
        val range = scope.bindMethod(QuerySpec.method(String::class.java, "substring", Int::class.java, Int::class.java))
        verify(range.call2("Meguviz", 1, 4) == "egu")
        val arguments = arrayOf<Any?>(1, 4)
        verify(range.call("Meguviz", *arguments) == "egu")
    }
    CodeScope.open(ArgumentProbe::class.java.classLoader).use { scope ->
        val probe = ArgumentProbe()
        val echo = scope.bindMethod(QuerySpec.method(ArgumentProbe::class.java, "echo", Any::class.java))
        val nullable: Any? = null
        verify(echo.call1(probe, nullable) == null)
        verify(echo.call(probe, nullable) == null)
        // Pass the array as one argument and preserve its identity, including its null element.
        val values = arrayOf<Any?>("first", null, 3)
        verify(echo.call1(probe, values) === values)
        verify(echo.call(probe, values) === values)
        verify(echo.invoke(probe, arrayOf<Any?>(values)) === values)
    }
    Files.createDirectories(Path.of("build"))
    // A URL holds no quote or backslash, so it needs no JSON escaping.
    val origin = CodeScope::class.java.protectionDomain.codeSource.location
    Files.writeString(Path.of("build/kotlin-consumer.json"), "{\"tests\":$tests,\"java\":17,\"status\":\"passed\",\"origin\":\"$origin\"}")
    println("Kotlin independent consumer TESTS=$tests")
}
