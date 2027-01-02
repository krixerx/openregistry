package com.openregistry.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.util.Timeout;
import org.cibseven.connect.httpclient.impl.HttpConnectorImpl;
import org.junit.jupiter.api.Test;

/** A connector call gives up on a service that does not answer. */
class OutboundTimeoutTest {

  @Test
  @org.junit.jupiter.api.Timeout(10)
  void aSilentServiceIsGivenUp() throws Exception {
    HttpConnectorImpl connector = new HttpConnectorImpl();
    try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        CloseableHttpClient client =
            OutboundCredentialsInterceptor.client(Timeout.ofMilliseconds(300))) {
      connector.setHttpClient(client);
      String url =
          "http://"
              + InetAddress.getLoopbackAddress().getHostAddress()
              + ":"
              + silent.getLocalPort()
              + "/";

      assertThatThrownBy(() -> connector.createRequest().url(url).get().execute())
          .hasRootCauseInstanceOf(SocketTimeoutException.class);
    }
  }

  @Test
  void theRendererOfTheDocumentServiceHasTimeToAnswer() {
    assertThat(OutboundCredentialsInterceptor.READ_TIMEOUT.toSeconds()).isBetween(46L, 90L);
  }
}
