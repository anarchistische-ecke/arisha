package ru.vzljot.platform.integration;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import ru.vzljot.platform.common.ApiException;

/** Actual Microsoft JDBC transport, exclusively against owned IPv4 loopback endpoints. */
@Timeout(35)
class VzljotSqlNetworkFailureTest {
    static VzljotSqlConnection source(int port) {
        return new VzljotSqlConnection(new VzljotSqlProperties(true,"127.0.0.1",port,
            "synthetic_network_fixture","synthetic_reader","synthetic_never_sent_password","",""));
    }
    static void sanitized(ApiException error) {
        assertEquals("VZLJOT_READ_FAILED",error.code());assertNull(error.getCause());assertEquals(0,error.getSuppressed().length);
        for(var privateValue:new String[]{"127.0.0.1","synthetic_network_fixture","synthetic_reader","synthetic_never_sent_password"})
            assertFalse(error.toString().contains(privateValue));
    }
    @Test void refusedLoopbackConnectionIsBoundedAndReleasesReadAdmission() throws Exception {
        int port;try(var listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {port=listener.getLocalPort();}
        var source=source(port);var invoked=new AtomicBoolean();long start=System.nanoTime();
        var probe=source.probe();assertEquals("UNAVAILABLE",probe.state());assertEquals("CONNECTION_FAILED",probe.reasonCode());
        assertTrue(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(15));
        sanitized(assertThrows(ApiException.class,()->source.read(connection->{invoked.set(true);return "unexpected";})));
        assertFalse(invoked.get());assertEquals("CONNECTION_FAILED",source.probe().reasonCode());
    }
    static class SilentEndpoint implements AutoCloseable {
        final ServerSocket listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));
        final CountDownLatch connected=new CountDownLatch(1),prelogin=new CountDownLatch(1),release=new CountDownLatch(1);
        final Thread worker;
        volatile Socket peer;volatile Exception problem;
        SilentEndpoint() throws Exception {
            worker=Thread.ofPlatform().daemon(true).start(()->{
                try(var socket=listener.accept()) {
                    peer=socket;connected.countDown();socket.setSoTimeout(5000);
                    if(socket.getInputStream().read()>=0) prelogin.countDown();
                    release.await(30,TimeUnit.SECONDS); // Intentionally never responds to TDS prelogin.
                } catch(Exception error) {if(!listener.isClosed()) problem=error;}
            });
        }
        public void close() throws Exception {
            listener.close();release.countDown();if(peer!=null) peer.close();worker.join(5000);assertFalse(worker.isAlive());
            assertNull(problem);
        }
    }
    @Test void silentRealPreloginTimesOutWhileCompetingProbesRemainNonblocking() throws Exception {
        var called=new AtomicBoolean();
        try(var endpoint=new SilentEndpoint()) {
            var source=source(endpoint.listener.getLocalPort());long started=System.nanoTime();
            var task=new FutureTask<>(()->source.read(connection->{called.set(true);return "unexpected";}));
            var caller=Thread.ofPlatform().start(task);
            try {
                assertTrue(endpoint.connected.await(5,TimeUnit.SECONDS));assertTrue(endpoint.prelogin.await(5,TimeUnit.SECONDS));
                assertTimeoutPreemptively(Duration.ofSeconds(1),()->assertEquals("CONNECTION_BUSY",source.probe().reasonCode()));
                var error=assertThrows(ExecutionException.class,()->task.get(15,TimeUnit.SECONDS));
                assertInstanceOf(ApiException.class,error.getCause());sanitized((ApiException)error.getCause());
                long elapsed=System.nanoTime()-started;assertTrue(elapsed>=TimeUnit.SECONDS.toNanos(1));assertTrue(elapsed<TimeUnit.SECONDS.toNanos(15));
                assertFalse(called.get());
                // A fresh connection failure, rather than BUSY, proves the actual
                // driver's failed physical connection released process admission.
                endpoint.listener.close();endpoint.release.countDown();if(endpoint.peer!=null) endpoint.peer.close();
                assertEquals("CONNECTION_FAILED",source.probe().reasonCode());
            } finally {
                endpoint.release.countDown();if(endpoint.peer!=null) endpoint.peer.close();caller.interrupt();caller.join(5000);assertFalse(caller.isAlive());
            }
        }
    }
}
