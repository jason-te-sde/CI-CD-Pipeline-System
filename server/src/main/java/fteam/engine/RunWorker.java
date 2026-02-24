package fteam.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;

public class RunWorker extends Worker {

  private final String configurationString;
  private final File repoDir;

  private RunWorker(String configStr, File repoDir) {
    this.configurationString = configStr;
    this.repoDir = repoDir;
  }

  public static RunWorker fromFileString(String fileString, File repoDir) {
    return new RunWorker(fileString, repoDir);
  }

  @Override
  public void run() {
    PipelineConfig cfg = PipelineConfig.fromFile(configurationString);

    if (!cfg.isvalidConfig()) {
      for (String s : cfg.getVerificationMsg()) addMessage(s);
      setWorkDone();
      return;
    }

    if (repoDir == null || !repoDir.exists() || !repoDir.isDirectory()) {
      addMessage("ERROR: repo directory is invalid: " + repoDir);
      setWorkDone();
      return;
    }

    addMessage("OK: pipeline configuration is valid.");
    addMessage("Run Plan (commands WILL be executed)");
    addMessage("pipeline: " + cfg.getName());
    addMessage("repo: " + repoDir.getAbsolutePath());
    addMessage("");

    List<Job> plan = cfg.getExcutionSequence();

    int success = 0, failed = 0, skipped = 0;

    for (Job j : plan) {
      addMessage("==> " + j.getStage() + " / " + j.getName());

      int jobExit = runOneJob(j);
      if (jobExit == 0) {
        success++;
        addMessage("==> RESULT: SUCCESS");
        addMessage("");
      } else {
        failed++;
        addMessage("==> RESULT: FAILED (exit=" + jobExit + ")");
        addMessage("Stopping pipeline (fail-fast).");
        break;
      }
    }
    addMessage("");
    addMessage("Summary:");
    addMessage("  success: " + success);
    addMessage("  failed: " + failed);
    addMessage("  skipped: " + skipped);

    setWorkDone();
  }

  private int runOneJob(Job j) {
    List<String> script = j.getScripts();
    if (script == null || script.isEmpty()) {
      addMessage("WARNING: job has empty script, treat as success.");
      return 0;
    }

    for (String cmd : script) {
      addMessage("$ " + cmd);
      int exit = runCommand(cmd);
      if (exit != 0) return exit;
    }

    return 0;
  }

  private int runCommand(String cmd) {
    try {
      ProcessBuilder pb = new ProcessBuilder("bash", "-c", cmd);
      pb.directory(repoDir);
      pb.redirectErrorStream(true);

      Process p = pb.start();

      try (BufferedReader br =
          new BufferedReader(new InputStreamReader(p.getInputStream()))) {
        String line;
        while ((line = br.readLine()) != null) {
          addMessage(line);
        }
      }
      return p.waitFor();
    } catch (Exception e) {
      addMessage("ERROR: exception while executing command: " + e.getMessage());
      return 1; // non-zero -> fail
    }
  }
}