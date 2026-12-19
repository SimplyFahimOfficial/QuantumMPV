package com.quantummpv.app.repository.ai

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CustomAiEndpointTest {
  @Test
  fun httpsAnywhereButPlainHttpOnlyToThisDeviceOrAPrivateLiteral() {
    assertNull(OpenAiClient.customEndpointProblem("https://gateway.example.com/v1/"))
    assertNull(OpenAiClient.customEndpointProblem("http://localhost:1234/v1"))
    assertNull(OpenAiClient.customEndpointProblem("http://127.0.0.1:11434/v1"))
    assertNull(OpenAiClient.customEndpointProblem("http://192.168.1.10:1234/v1"))
    assertNull(OpenAiClient.customEndpointProblem("http://[fd12::5]:8080/v1"))

    // A key in cleartext over the internet, or to a name DNS could point anywhere.
    assertNotNull(OpenAiClient.customEndpointProblem("http://8.8.8.8/v1"))
    assertNotNull(OpenAiClient.customEndpointProblem("http://myserver.lan/v1"))
    assertNotNull(OpenAiClient.customEndpointProblem("http://api.example.com/v1"))
    // Credentials, queries and non-HTTP schemes are refused.
    assertNotNull(OpenAiClient.customEndpointProblem("https://user:pass@example.com/v1"))
    assertNotNull(OpenAiClient.customEndpointProblem("https://example.com/v1?key=x"))
    assertNotNull(OpenAiClient.customEndpointProblem("ftp://example.com"))
    assertNotNull(OpenAiClient.customEndpointProblem(""))
  }
}
