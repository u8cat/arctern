package pl.u8cat.arctern

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Lifecycle.State
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import pl.u8cat.arctern.ui.map.MapLife

class MapLifeTest {
    private val steps = mutableListOf<String>()
    private val life = MapLife({ steps += "start" }, { steps += "resume" }, { steps += "pause" }, { steps += "stop" }, { steps += "destroy" })

    @Test
    fun followsTheLifecycleUpAndDownOnce() {
        life.to(State.CREATED)
        life.to(State.STARTED)
        life.to(State.RESUMED)
        life.to(State.RESUMED)
        life.to(State.STARTED)
        life.to(State.CREATED)
        life.to(State.CREATED)
        assertEquals(listOf("start", "resume", "pause", "stop"), steps)
    }

    @Test
    fun aJumpTakesEveryStepBetween() {
        life.to(State.RESUMED)
        life.to(State.DESTROYED)
        assertEquals(listOf("start", "resume", "pause", "stop"), steps)
    }

    private class Owner(state: State) : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = state }
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun aNewLifecycleIsJoinedWhereItIsWithoutStoppingTheMap() {
        // A tab shown again: Navigation gives its screen a new lifecycle while the old one is still on show.
        val leave = life.follow(Owner(State.RESUMED).lifecycle)
        assertEquals(listOf("start", "resume"), steps)
        leave()
        life.follow(Owner(State.RESUMED).lifecycle)
        assertEquals(listOf("start", "resume"), steps)
        // One that is behind (the app went to the background) brings the map down to it.
        life.follow(Owner(State.CREATED).lifecycle)
        assertEquals(listOf("start", "resume", "pause", "stop"), steps)
    }

    @Test
    fun aJoinedLifecycleIsFollowedUntilLeft() {
        val owner = Owner(State.CREATED)
        val leave = life.follow(owner.lifecycle)
        owner.registry.currentState = State.RESUMED
        owner.registry.currentState = State.CREATED
        leave()
        owner.registry.currentState = State.RESUMED
        assertEquals(listOf("start", "resume", "pause", "stop"), steps)
    }

    @Test
    fun endStopsFirstAndThenNothingMore() {
        life.to(State.RESUMED)
        life.end()
        life.end()
        life.to(State.RESUMED)
        assertEquals(listOf("start", "resume", "pause", "stop", "destroy"), steps)
    }
}
