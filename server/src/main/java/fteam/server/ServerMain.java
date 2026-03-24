package fteam.server;

public class ServerMain {
  public static void main(String[] args) {
    try {
      new ServerAgent().start();
    } catch (Exception e) {
      e.printStackTrace();
    }
  }
}