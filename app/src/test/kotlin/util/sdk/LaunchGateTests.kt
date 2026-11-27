package org.jellyfin.androidtv.util.sdk

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.UUID

class LaunchGateTests : FunSpec({
	val item = UUID.randomUUID()
	val other = UUID.randomUUID()

	test("a second launch of the same item while the first is pending is ignored") {
		val gate = LaunchGate<UUID>()
		gate.tryStart(item) shouldBe true
		gate.tryStart(item) shouldBe false
	}

	test("another item can launch while one is pending") {
		val gate = LaunchGate<UUID>()
		gate.tryStart(item) shouldBe true
		gate.tryStart(other) shouldBe true
	}

	test("the item can launch again once its launch finished or failed") {
		val gate = LaunchGate<UUID>()
		gate.tryStart(item) shouldBe true
		gate.finish(item)
		gate.tryStart(item) shouldBe true
	}
})
