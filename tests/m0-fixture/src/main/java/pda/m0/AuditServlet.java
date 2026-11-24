package pda.m0;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.apache.skywalking.apm.toolkit.trace.TraceContext;

@WebServlet("/orders/audit")
public final class AuditServlet extends HttpServlet {
  private static final Timeout CONNECTION_TIMEOUT = Timeout.ofSeconds(2);
  private static final Timeout RESPONSE_TIMEOUT = Timeout.ofSeconds(18);
  private final boolean isWebService = "webservice".equals(System.getenv("PDA_M0_ROLE"));
  private final CloseableHttpClient client = createClient();

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (!isWebService) {
      response.sendError(HttpServletResponse.SC_NOT_FOUND);
      return;
    }
    int delay;
    try {
      delay = SlowRequest.delayMs(request.getParameterValues("delayMs"));
    } catch (IllegalArgumentException exception) {
      response.sendError(HttpServletResponse.SC_BAD_REQUEST, exception.getMessage());
      return;
    }
    try {
      int upstreamStatus =
          client.execute(new HttpGet(auditUri(delay)), message -> message.getCode());
      if (upstreamStatus != HttpServletResponse.SC_OK) {
        response.sendError(HttpServletResponse.SC_BAD_GATEWAY);
        return;
      }
      String traceId = TraceContext.traceId();
      if (!traceId.isBlank() && !"N/A".equals(traceId)) {
        response.setHeader("X-Trace-Id", traceId);
      }
      response.setContentType("application/json;charset=UTF-8");
      response.getWriter().write("{\"audited\":true}");
    } catch (IOException | URISyntaxException exception) {
      getServletContext().log("模拟审核调用失败", exception);
      if (!response.isCommitted()) {
        response.sendError(HttpServletResponse.SC_BAD_GATEWAY);
      }
    }
  }

  @Override
  public void destroy() {
    try {
      client.close();
    } catch (IOException exception) {
      getServletContext().log("关闭模拟审核客户端失败", exception);
    }
  }

  private static URI auditUri(int delay) throws URISyntaxException {
    return new URIBuilder(System.getenv("PDA_M0_M_SERVICE"))
        .setParameter("delayMs", Integer.toString(delay))
        .build();
  }

  private static CloseableHttpClient createClient() {
    var connectionManager =
        PoolingHttpClientConnectionManagerBuilder.create()
            .setDefaultConnectionConfig(
                ConnectionConfig.custom()
                    .setConnectTimeout(CONNECTION_TIMEOUT)
                    .setSocketTimeout(RESPONSE_TIMEOUT)
                    .build())
            .build();
    return HttpClients.custom()
        .setConnectionManager(connectionManager)
        .setDefaultRequestConfig(
            RequestConfig.custom()
                .setConnectionRequestTimeout(CONNECTION_TIMEOUT)
                .setResponseTimeout(RESPONSE_TIMEOUT)
                .build())
        .disableAutomaticRetries()
        .disableRedirectHandling()
        .build();
  }
}
