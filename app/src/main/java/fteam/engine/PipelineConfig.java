package fteam.engine;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.yaml.snakeyaml.Yaml;

public class PipelineConfig {
  private Set<String> stages;
  private String name;
  private String description;
  private List<Job> jobs;
  private List<Job> excutionSequence=new ArrayList<>();
  private List<String> messages=new ArrayList<>();
  private boolean isValid;
  private enum State {
    VISITING, VISITED
  }

  private PipelineConfig(Set<String> stages, String name, String description, List<Job> jobs){
    this.stages=stages;
    this.name=name;
    this.description=description;
    this.jobs=jobs;
  }

  private void verifyAndBuild(){
    isValid = true;

    verifyStages();
    verifyJobs();
    buildJobGraph();

    if (!messages.isEmpty()) {
      isValid = false;
    }
  }

  private void verifyJobs() {
    Set<String> jobNames = new HashSet<>();

    for (Job job : jobs) {
      if (!jobNames.add(job.getName())) {
        messages.add("duplicate job name: " + job.getName());
      }

      if (!stages.contains(job.getStage())) {
        messages.add("job " + job.getName() +
            " uses undefined stage " + job.getStage());
      }
    }

  }

  private void verifyStages() {
    if (stages == null || stages.isEmpty()) {
      messages.add("no stages defined");
    }
  }


  private void buildJobGraph(){
    // TODO:
    Map<String, Job> jobMap = new HashMap<>();
    Map<String, State> state = new HashMap<>();
    for (Job job : jobs) {
      jobMap.put(job.getName(), job);
    }
    for (Job job : jobs) {
      for (String dep : job.getNeeds()) {
        if (!jobMap.containsKey(dep)) {
          messages.add("job " + job.getName() +
              " needs unknown job " + dep);
        }
      }
    }
    for (Job job : jobs) {
      if (!state.containsKey(job.getName())) {
        dfs(job.getName(), jobMap, state, new ArrayList<>());
      }
    }
  }
  private boolean dfs(
      String jobName,
      Map<String, Job> jobMap,
      Map<String, State> state,
      List<String> path
  ) {
    if (state.get(jobName) == State.VISITING) {
      messages.add("cycle detected: " + path + " -> " + jobName);
      return false;
    }

    if (state.get(jobName) == State.VISITED) return true;

    state.put(jobName, State.VISITING);
    path.add(jobName);

    for (String dep : jobMap.get(jobName).getNeeds()) {
      if (!dfs(dep, jobMap, state, path)) return false;
    }

    state.put(jobName, State.VISITED);
    path.remove(path.size() - 1);
    return true;
  }

  public boolean isvalidConfig(){
    return isValid;
  }

  public List<String> getVerificationMsg(){
    return messages;
  }

  public static PipelineConfig fromFile(String path) {
    return null;
  }

  public static PipelineConfig fromFile(File file) throws FileNotFoundException {
    // TODO:
    Yaml yaml = new Yaml();
    Map<String, Object> root = yaml.load(new FileInputStream(file));
    Map<String, Object> pipeline = (Map<String, Object>) root.get("pipeline");
    String name = (String) pipeline.get("name");
    String description = (String) pipeline.get("description");
    List<String> stages = (List<String>) root.get("stages");
    List<Job> jobs = new ArrayList<>();
    for (Map.Entry<String, Object> entry : root.entrySet()) {
      String key = entry.getKey();
      if (key.equals("pipeline") || key.equals("stages")) continue;
      String jobName = key;
      Map<String, Object> jobMap = (Map<String, Object>) entry.getValue();

      jobs.add(Job.fromYaml(jobName, jobMap));
    }
    PipelineConfig config =
        new PipelineConfig(
            new HashSet<>(stages),
            name,
            description,
            jobs
        );

    config.verifyAndBuild();
    return config;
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
