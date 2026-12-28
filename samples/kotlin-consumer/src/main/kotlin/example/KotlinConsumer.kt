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

fun main() {
    check(Runtime.version().feature() == 17)
    CodeScope.open(String::class.java.classLoader).use { scope ->
        // Int::class.java is the primitive int class; call(...) is the varargs form of invoke(receiver, arrayOf(...)).
        val plan = scope.bindMethod(QuerySpec.method(String::class.java, "substring", Int::class.java))
        check(plan.call("Meguviz", 4) == "viz")
    }
    Files.createDirectories(Path.of("build"))
    // A URL holds no quote or backslash, so it needs no JSON escaping.
    val origin = CodeScope::class.java.protectionDomain.codeSource.location
    Files.writeString(Path.of("build/kotlin-consumer.json"), "{\"tests\":2,\"java\":17,\"status\":\"passed\",\"origin\":\"$origin\"}")
    println("Kotlin independent consumer TESTS=2")
}
