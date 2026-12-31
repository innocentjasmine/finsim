package io.github.mhnuk2007.finsim.load;

import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;

/** Observe pool acquisition and return at nanosecond resolution, including sub-ms leases. */
final class LoadDatabase extends HikariDataSource {
  static final int POOL = 8;

  record Lease(long waitNs, long holdNs) {}

  final LongAdder commits = new LongAdder();
  final LongAdder commitNs = new LongAdder();
  private final ThreadLocal<List<Lease>> leases = new ThreadLocal<>();

  LoadDatabase() {
    int port = Integer.parseInt(System.getenv("LOAD_PORT"));
    setJdbcUrl("jdbc:postgresql://127.0.0.1:" + port + "/postgres");
    setUsername("benchmark");
    setPassword(Objects.requireNonNull(System.getenv("LOAD_PASSWORD")));
    setMaximumPoolSize(POOL);
  }

  void begin() {
    leases.set(new ArrayList<>());
  }

  List<Lease> finish() {
    var result = leases.get();
    leases.remove();
    return result;
  }

  @Override
  public Connection getConnection() throws SQLException {
    var sample = leases.get();
    if (sample == null) return super.getConnection();
    long start = System.nanoTime();
    Connection delegate = super.getConnection();
    long acquired = System.nanoTime();
    return (Connection)
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              try {
                long started = method.getName().equals("commit") ? System.nanoTime() : 0;
                Object value = method.invoke(delegate, args);
                if (method.getName().equals("commit")) {
                  commitNs.add(System.nanoTime() - started);
                  commits.increment();
                }
                if (method.getName().equals("close")) {
                  sample.add(new Lease(acquired - start, System.nanoTime() - acquired));
                }
                return value;
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
  }
}
