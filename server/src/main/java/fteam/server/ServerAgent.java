package fteam.server;

import com.sun.net.httpserver.HttpServer;
import fteam.server.handler.VerifyHandler;
import java.net.InetSocketAddress;

public class ServerAgent {
  public void start() throws Exception {

    HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
    server.createContext("/verify", new VerifyHandler());
    server.start();
    System.out.println("Server started on 8080");
  }
}
