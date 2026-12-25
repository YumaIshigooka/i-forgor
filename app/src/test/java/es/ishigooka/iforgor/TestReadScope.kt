package es.ishigooka.iforgor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** A display-read scope for tests that do not exercise the display read. */
internal fun testReadScope(): CoroutineScope = CoroutineScope(Dispatchers.Unconfined)
