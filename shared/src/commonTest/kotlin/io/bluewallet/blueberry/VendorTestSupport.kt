package io.bluewallet.blueberry

/**
 * [vendorLibraryStatus] without the Perseverus line. The macOS desktop libraries are not committed (they need
 * a Mac to build), so a Mac fails that one check; the other units are still checked everywhere, and
 * PerseverusStatusTest checks the Perseverus library where it exists.
 */
internal fun vendorStatusExceptPerseverus(): List<String> = vendorLibraryStatus().filterNot { it.startsWith("perseverus:") }.ifEmpty { listOf("ok") }
