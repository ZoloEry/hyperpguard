package okhttp3;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/** JVM-only fixture for NetGuard's custom DNS discovery; never performs a lookup. */
public interface Dns {
    List<InetAddress> lookup(String host) throws UnknownHostException;

    final class TestDns implements Dns {
        @Override
        public List<InetAddress> lookup(String host) {
            throw new AssertionError("The test must not perform real DNS lookups");
        }
    }
}
