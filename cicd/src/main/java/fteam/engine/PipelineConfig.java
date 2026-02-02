package fteam.engine;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;
import java.util.Set;

public class PipelineConfig {
  private Set<String> stages;
  private String name;
  private String description;
  private List<Job> jobs;
  private List<Job> excutionSequence;

  public void build() throws InvalidConfigException {}

  public static PipelineConfig fromFile(String path) {
    return null;
  }

  public static PipelineConfig fromFile(File file) throws FileNotFoundException {
    return null;
  }

  public Set<String> getStages() {
    return stages;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public List<Job> getJobs() {
    return jobs;
  }

  public List<Job> getExcutionSequence() {
    return excutionSequence;
  }

  
  
}
