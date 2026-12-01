package org.fischman.nomlog.uitest

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runners.BlockJUnit4ClassRunner
import org.junit.runners.model.FrameworkMethod
import kotlin.random.Random

/**
 * Runs a class's tests in an order shuffled by the instrumentation argument `seed` (`-e seed N`), to check that they
 * don't depend on one another; without it, in JUnit's usual order. (AndroidJUnitRunner ignores JUnit's @OrderWith.)
 */
class ShuffledOrder(klass: Class<*>) : BlockJUnit4ClassRunner(klass) {
    override fun getChildren(): List<FrameworkMethod> {
        val seed = InstrumentationRegistry.getArguments().getString("seed")?.toIntOrNull() ?: return super.getChildren()
        return super.getChildren().shuffled(Random(seed)).also { order ->
            Log.i("ShuffledOrder", "seed $seed: ${order.joinToString { it.name }}")
        }
    }
}
