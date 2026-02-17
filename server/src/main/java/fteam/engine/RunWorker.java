package fteam.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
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
    // ========== 1. Parse and validate configuration ==========
    PipelineConfig cfg = PipelineConfig.fromFile(configurationString);

    if (!cfg.isvalidConfig()) {
      addMessage("ERROR: Invalid pipeline configuration");
      for (String s : cfg.getVerificationMsg()) {
        addMessage("  - " + s);
      }
      setWorkDone();
      return;
    }

    // ========== 2. Validate repository directory ==========
    if (repoDir == null || !repoDir.exists() || !repoDir.isDirectory()) {
      addMessage("ERROR: Repository directory is invalid: " + repoDir);
      setWorkDone();
      return;
    }

    // ========== 3. Print pipeline information ==========
    addMessage("========================================");
    addMessage("Starting Pipeline Execution");
    addMessage("========================================");
    addMessage("Pipeline: " + cfg.getName());
    if (cfg.getDescription() != null && !cfg.getDescription().isEmpty()) {
      addMessage("Description: " + cfg.getDescription());
    }
    addMessage("Repository: " + repoDir.getAbsolutePath());
    addMessage("");

    // ========== 4. Create callback for job logging ==========
    // Jobs will call this callback to send their output back to RunWorker
    Job.JobExecutionCallback callback = this::addMessage;

    // ========== 5. Create JobScheduler ==========
    JobScheduler scheduler = new JobScheduler(repoDir, callback);

    // ========== 6. Execute pipeline stage by stage ==========
    int totalJobs = cfg.getExcutionSequence().size();
    int successCount = 0;
    int failedCount = 0;
    boolean pipelineFailed = false;

    try {
      List<String> stages = cfg.getStagesInOrder();
      addMessage("Total stages: " + stages.size());
      addMessage("Total jobs: " + totalJobs);
      addMessage("");

      // Execute each stage in order
      for (String stageName : stages) {
        // Get all jobs for this stage
        List<Job> stageJobs = cfg.getJobs().stream()
            .filter(j -> j.getStage().equals(stageName))
            .collect(Collectors.toList());

        if (stageJobs.isEmpty()) {
          addMessage("Skipping empty stage: " + stageName);
          continue;
        }

        addMessage("Executing stage: " + stageName + " (" + stageJobs.size() + " jobs)");

        // Execute the stage using JobScheduler
        // Jobs within the stage can run in parallel based on dependencies
        boolean stageSuccess = scheduler.executeStage(stageName, stageJobs);

        if (stageSuccess) {
          // All jobs in stage succeeded
          successCount += stageJobs.size();
          addMessage("");
        } else {
          // Some jobs failed - count successes and failures
          for (Job job : stageJobs) {
            if (job.isSuccess()) {
              successCount++;
            } else if (job.isFailed()) {
              failedCount++;
            }
          }

          addMessage("");
          addMessage("✗ Stage " + stageName + " FAILED");
          addMessage("Stopping pipeline execution (fail-fast mode)");
          pipelineFailed = true;
          break; // Stop executing remaining stages
        }
      }

      // ========== 7. Print final status ==========
      if (!pipelineFailed) {
        addMessage("========================================");
        addMessage("✓ Pipeline Completed Successfully");
        addMessage("========================================");
      } else {
        addMessage("========================================");
        addMessage("✗ Pipeline FAILED");
        addMessage("========================================");
      }

    } catch (Exception e) {
      addMessage("ERROR: Pipeline execution failed with exception");
      addMessage("  " + e.getMessage());
      e.printStackTrace();

    } finally {
      // ========== 8. Cleanup and print summary ==========
      scheduler.shutdown();

      int skippedCount = totalJobs - successCount - failedCount;

      addMessage("");
      addMessage("Execution Summary:");
      addMessage("  Total jobs:    " + totalJobs);
      addMessage("  Succeeded:     " + successCount);
      addMessage("  Failed:        " + failedCount);
      addMessage("  Skipped:       " + skippedCount);

      setWorkDone();
    }
  }
}
