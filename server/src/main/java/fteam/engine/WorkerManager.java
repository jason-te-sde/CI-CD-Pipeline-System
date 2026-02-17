package fteam.engine;

import java.io.File;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class WorkerManager {
  private final Map<Integer, WorkerMonitor> workers = new ConcurrentHashMap<>();
  private final ExecutorService warmPool = Executors.newFixedThreadPool(64);

  public class WorkerMonitor {
    public final AtomicBoolean status = new AtomicBoolean(false);
    public final List<String> messages = new CopyOnWriteArrayList<>();
  }

  public int getVerifyWorker(String content) {
    Worker verifyWorker = VerifyWorker.fromFileString(content);
    WorkerMonitor monitor = new WorkerMonitor();
    verifyWorker.setMessages(monitor.messages);
    verifyWorker.setStatus(monitor.status);
    Integer id = (verifyWorker.toString() + Instant.now().toString()).hashCode();
    workers.put(id, monitor);
    warmPool.submit(verifyWorker);
    return id;
  }

  public int getDryrunWorker(String content) {
    Worker dryrunWorker = DryrunWorker.fromFileString(content);
    WorkerMonitor monitor = new WorkerMonitor();
    dryrunWorker.setMessages(monitor.messages);
    dryrunWorker.setStatus(monitor.status);

    Integer id = (dryrunWorker.toString() + java.time.Instant.now()).hashCode();
    workers.put(id, monitor);
    warmPool.submit(dryrunWorker);
    return id;
  }

  public int getRunWorker(String content, String commit, String branch) {
    Worker runWorker = RunWorker.fromFileString(content, new File(".")); // 先默认当前目录

    WorkerMonitor monitor = new WorkerMonitor();
    runWorker.setMessages(monitor.messages);
    runWorker.setStatus(monitor.status);

    Integer id = (runWorker.toString() + java.time.Instant.now()).hashCode();
    workers.put(id, monitor);

    warmPool.submit(runWorker);
    return id;
  }


  public boolean getWorkerStatus(int id) {
    boolean isDone = workers.get(id).status.get();
    return isDone;
  }

  public List<String> getWorkerMessages(int id) {
    return workers.get(id).messages;
  }

  public void removeWorker(int id) {
    workers.remove(id);
  }
}
