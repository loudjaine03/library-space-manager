package com.espacelib.common.corba;

import com.espacelib.common.util.Threads;
import java.util.Properties;
import java.util.logging.Logger;
import org.omg.CORBA.ORB;
import org.omg.PortableServer.POA;
import org.omg.PortableServer.POAHelper;
import org.omg.PortableServer.Servant;

/**
 * Owns a CORBA ORB (Object Request Broker). Used by both sides:
 *  - the SERVER activates the BookingService servant and publishes its IOR;
 *  - each CLIENT turns the server's IOR into a stub, and also activates its
 *    own BookingListener servant so the server can call it back.
 *
 * JacORB is used when it is on the class path (normal build).
 */
public final class OrbManager {

    private static final Logger LOG = Logger.getLogger(OrbManager.class.getName());

    private ORB orb;
    private POA rootPoa;

    /**
     * @param host        IP address written into our object references
     * @param port        listening port (0 = automatic)
     * @param timeoutMs   client-side timeout for remote calls
     * @param maxThreads  size of the server-side thread pool
     */
    public synchronized void start(String host, int port, int timeoutMs, int maxThreads) throws Exception {
        Properties p = new Properties();
        if (jacorbAvailable()) {
            p.setProperty("org.omg.CORBA.ORBClass", "org.jacorb.orb.ORB");
            p.setProperty("org.omg.CORBA.ORBSingletonClass", "org.jacorb.orb.ORBSingleton");
            p.setProperty("OAIAddr", host);
            if (port > 0) p.setProperty("OAPort", String.valueOf(port));
            // Server side: pool of threads that execute incoming requests in parallel.
            p.setProperty("jacorb.poa.thread_pool_min", "4");
            p.setProperty("jacorb.poa.thread_pool_max", String.valueOf(maxThreads));
            p.setProperty("jacorb.poa.queue_max", "1000");
            // Client side: never wait forever for a remote call.
            p.setProperty("jacorb.connection.client.pending_reply_timeout", String.valueOf(timeoutMs));
            p.setProperty("jacorb.connection.client.connect_timeout", String.valueOf(Math.min(timeoutMs, 3000)));
            p.setProperty("jacorb.retries", "0");
            p.setProperty("jacorb.log.default.verbosity", "1");
            LOG.info("Starting JacORB on " + host + (port > 0 ? ":" + port : " (automatic port)"));
        } else {
            p.setProperty("com.sun.CORBA.ORBServerHost", host);
            if (port > 0) p.setProperty("com.sun.CORBA.ORBServerPort", String.valueOf(port));
            LOG.info("Starting the default Java ORB on " + host);
        }
        orb = ORB.init(new String[0], p);
        rootPoa = POAHelper.narrow(orb.resolve_initial_references("RootPOA"));
        rootPoa.the_POAManager().activate();
        Thread t = Threads.named("orb-main", true).newThread(() -> orb.run());
        t.start();
    }

    /** Activates a servant and returns its stringified object reference (IOR). */
    public synchronized String activate(Servant servant) throws Exception {
        return orb.object_to_string(rootPoa.servant_to_reference(servant));
    }

    /** IOR string -> CORBA object (narrow it with the generated Helper class). */
    public org.omg.CORBA.Object resolve(String ior) {
        return orb.string_to_object(ior);
    }

    public synchronized void shutdown() {
        if (orb == null) return;
        try {
            orb.shutdown(false);
            orb.destroy();
        } catch (RuntimeException ignored) {
            // closing anyway
        }
        orb = null;
    }

    public static boolean jacorbAvailable() {
        try {
            Class.forName("org.jacorb.orb.ORB");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
