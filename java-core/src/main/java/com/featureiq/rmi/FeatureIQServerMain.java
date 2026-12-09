package com.featureiq.rmi;

import com.featureiq.backend.LocalManagementServer;
import com.featureiq.util.FeatureIQLogger;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Standalone launcher for the FeatureIQ Java RMI server.
 */
public class FeatureIQServerMain {

    private static final Logger LOG = FeatureIQLogger.getLogger(FeatureIQServerMain.class);

    public static void main(String[] args) {
        String rmiPublicHost = System.getenv("FEATUREIQ_RMI_PUBLIC_HOST");
        if (rmiPublicHost != null && !rmiPublicHost.isBlank()
                && System.getProperty("java.rmi.server.hostname") == null) {
            System.setProperty("java.rmi.server.hostname", rmiPublicHost.trim());
        }
        int port = 1099;
        String envPort = System.getenv("FEATUREIQ_RMI_PORT");
        if (envPort != null && !envPort.isBlank()) {
            port = Integer.parseInt(envPort.trim());
        }

        try {
            Registry registry = LocateRegistry.createRegistry(port);
            FeatureIQServiceImpl service = new FeatureIQServiceImpl();
            registry.rebind(FeatureIQService.RMI_BIND_NAME, service);
            LocalManagementServer mgmtServer = LocalManagementServer.startDefault(service);
            LOG.info("FeatureIQ RMI Server listening on port " + port
                    + " as '" + FeatureIQService.RMI_BIND_NAME + "'");

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                mgmtServer.stop();
                service.shutdown();
            }));
            Thread.currentThread().join();
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "FeatureIQ RMI Server failed to start", e);
            System.exit(1);
        }
    }
}
