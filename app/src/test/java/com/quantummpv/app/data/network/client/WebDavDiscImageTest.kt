package com.quantummpv.app.data.network.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavDiscImageTest {
  @Test
  fun onlyIsoPathsAreTreatedAsDiscImages() {
    assertTrue(isDiscImage("/movies/Film.ISO"))
    assertTrue(isDiscImage("/movies/film.iso?token=1"))
    assertFalse(isDiscImage("/movies/film.mkv"))
    assertFalse(isDiscImage("/movies/iso/film.mp4"))
  }
}
