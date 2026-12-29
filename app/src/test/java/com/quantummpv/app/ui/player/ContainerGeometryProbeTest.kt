package com.quantummpv.app.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerGeometryProbeTest {
  @Test
  fun probesMediaLocationsOnly() {
    listOf("/storage/emulated/0/Movies/a.mp4", "/mnt/media_rw/usb/a.mkv", "/data/user/0/app/files/secure_media/a")
      .forEach { assertTrue(it, it.matches(ContainerGeometryProbe.mediaRoots)) }
    listOf("/proc/self/mem", "/dev/zero", "/system/etc/hosts", "relative/a.mp4")
      .forEach { assertFalse(it, it.matches(ContainerGeometryProbe.mediaRoots)) }
  }
}
