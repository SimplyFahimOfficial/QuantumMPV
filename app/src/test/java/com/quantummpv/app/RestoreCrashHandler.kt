package com.quantummpv.app

import org.junit.rules.ExternalResource

/** The real App replaces the JVM-wide crash handler; put the previous one back for the tests that follow. */
class RestoreCrashHandler : ExternalResource() {
  private var previous: Thread.UncaughtExceptionHandler? = null

  override fun before() {
    previous = Thread.getDefaultUncaughtExceptionHandler()
  }

  override fun after() = Thread.setDefaultUncaughtExceptionHandler(previous)
}
