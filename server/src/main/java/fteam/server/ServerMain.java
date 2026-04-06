package fteam.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ServerMain {

  private static final Logger logger = LoggerFactory.getLogger(ServerMain.class);

  public static void main(String[] args) {
    try {
      new ServerAgent().start();
    } catch (Exception e) {
      logger.error("Failed to start server", e);
    }
  }
}