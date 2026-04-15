package fteam.cli_client;

import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * CLI subcommand that fetches reports for pipelines, runs, stages, or jobs.
 */
@Command(
    name = "report",
    description = "Get reports of pipeline runs"
)
public class ReportSubcommand implements Callable<Integer> {

  @Option(
      names = {"--pipeline"},
      description = "Specify the name of a pipeline of which reports are requested",
      defaultValue = "",
      paramLabel = "PIPELINE_NAME")
  String pipelineName;

  @Option(
      names = {"--run"},
      description = "Specify the id of a specific pipeline run",
      defaultValue = "",
      paramLabel = "RUN_NUMBER")
  String runNo;

  @Option(
      names = {"--stage"},
      description = "Specify a stage of a pipeline run",
      defaultValue = "",
      paramLabel = "STAGE_NAME")
  String stage;

  @Option(
      names = {"--job"},
      description = "Specify a job of a stage of a pipeline run",
      defaultValue = "",
      paramLabel = "JOB_NAME")
  String jobName;

  /**
   * Creates the report CLI subcommand.
   */
  public ReportSubcommand() {
  }

  /**
   * Sends a report request using the selected pipeline, run, stage, and job filters.
   *
   * @return exit code {@code 0} on success or {@code 1} when the requested option combination is invalid
   */
  @Override
  public Integer call() {
    if (pipelineName == null || pipelineName.isBlank()) {
      System.err.println("Error: --pipeline option cannot be empty. You must provide one.");
      return 1;
    }

    String run = (runNo == null || runNo.isBlank()) ? null : runNo;
    String st = (stage == null || stage.isBlank()) ? null : stage;
    String job = (jobName == null || jobName.isBlank()) ? null : jobName;

    if (st != null && run == null) {
      System.err.println("Error: --stage requires --run");
      return 1;
    }

    if (job != null && st == null) {
      System.err.println("Error: --job requires --stage");
      return 1;
    }

    if (run != null) {
      try {
        Integer.parseInt(run);
      } catch (NumberFormatException e) {
        System.err.println("Error: --run must be an integer");
        return 1;
      }
    }

    RequestAgent.MESSAGES.clear();
    RequestAgent.getReportByPath(pipelineName, run, st, job);

    for (String s : RequestAgent.MESSAGES) {
      System.out.println(s);
    }
    return 0;
  }
}
