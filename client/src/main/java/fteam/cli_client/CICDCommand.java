package fteam.cli_client;

import java.util.concurrent.Callable;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(
    name = "cicd",
    description = "A cicd cli tool",
    version = "0.1.0",
    subcommands = {
        VerifySubcommand.class,
        DryrunSubcommand.class,
        RunSubcommand.class,
        ReportSubcommand.class
    }
)
public class CICDCommand implements Callable<Integer> {

  @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show help message")
  boolean helpRequested;

  @Option(names = {"-V", "--version"}, versionHelp = true, description = "Show version information")
  boolean versionRequested;

  public static void main(String[] args) {
    int exitcode = new CommandLine(new CICDCommand()).execute(args);
    System.exit(exitcode);
  }

  @Override
  public Integer call() {
    CommandLine.usage(this, System.out);
    return 0;
  }
}