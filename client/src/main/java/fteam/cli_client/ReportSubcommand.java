package fteam.cli_client;

import java.util.concurrent.Callable;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(
    name = "report",
    description = "Get reports of pipeline runs",
    mixinStandardHelpOptions = true)
public class ReportSubcommand implements Callable<Integer> {

  @Option(
      names = {"--pipeline"},
      description = "Specify the name of a pipeline of which reports are requested",
      defaultValue = "",
      paramLabel = "PIPELINE_NAME")
  String pipelineName;

  @Option(
      names = {"--run"},
      description = "Specify the id of a specific a pipeline run",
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
      description = "Specify a stage of a pipeline run",
      defaultValue = "",
      paramLabel = "JOB_NAME")
  String jobName;

  @Override
  public Integer call() {
    if (pipelineName.isEmpty()) {
      System.err.println("Error: --pipeline option cannot be empty. You must give one.");
      return 1;
    }
    RequestAgent.requestReportWorker(pipelineName, runNo, stage, jobName);
    for (String s : RequestAgent.MESSAGES) {
      System.out.println(s);
    }
    return 0;
  }
}
