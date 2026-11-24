package pda.m0;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.SQLException;
import org.postgresql.ds.PGSimpleDataSource;

@WebServlet("/internal/audit")
public final class QueryServlet extends HttpServlet {
  private static final String AUDIT_QUERY = "SELECT 1 FROM pg_sleep(?)";
  private static final double MILLIS_PER_SECOND = 1_000.0;
  private static final int QUERY_TIMEOUT_SECONDS = 15;
  private static final int LOGIN_TIMEOUT_SECONDS = 2;
  private static final int SOCKET_TIMEOUT_SECONDS = 17;
  private final boolean isMService = "mservice".equals(System.getenv("PDA_M0_ROLE"));
  private final PGSimpleDataSource dataSource = createDataSource();

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (!isMService) {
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
      query(delay);
      response.setStatus(HttpServletResponse.SC_OK);
    } catch (SQLException exception) {
      getServletContext().log("模拟审核查询失败", exception);
      response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
    }
  }

  private void query(int delayMs) throws SQLException {
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(AUDIT_QUERY)) {
      statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
      statement.setDouble(1, delayMs / MILLIS_PER_SECOND);
      try (var rows = statement.executeQuery()) {
        if (!rows.next()) {
          throw new SQLException("模拟审核未返回结果");
        }
      }
    }
  }

  private static PGSimpleDataSource createDataSource() {
    var source = new PGSimpleDataSource();
    if ("mservice".equals(System.getenv("PDA_M0_ROLE"))) {
      source.setUrl(System.getenv("PDA_M0_DB_URL"));
      source.setUser(System.getenv("PDA_M0_DB_USER"));
      source.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);
      source.setSocketTimeout(SOCKET_TIMEOUT_SECONDS);
    }
    return source;
  }
}
