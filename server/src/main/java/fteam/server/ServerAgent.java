package fteam.server;

import fteam.engine.WorkerManager;
import fteam.server.handler.DryrunHandler;
import fteam.server.handler.MetricsHandler;
import fteam.server.handler.PipelineRouter;
import fteam.server.handler.ReportHandler;
import fteam.server.handler.RunHandler;
import java.net.InetSocketAddress;

import com.sun.net.httpserver.HttpServer;

import fteam.server.handler.VerifyHandler;

public class ServerAgent {
  public void start() throws Exception {

    HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
    WorkerManager wm = new WorkerManager();
    server.createContext("/api/pipelines/verify", new VerifyHandler());
    server.createContext("/api/pipelines/dryrun", new DryrunHandler());
    server.createContext("/api/pipelines/run", new RunHandler(wm));
    server.createContext("/api/pipelines/report", new ReportHandler());
    server.createContext("/api/pipelines/", new PipelineRouter());
    server.createContext("/metrics", new MetricsHandler());

    server.setExecutor(null);
    server.start();
    System.out.println("Server started on 8080");
  }
}
