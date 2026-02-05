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
    verifyEmptyStages();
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
  private void verifyEmptyStages() {
    Map<String, Integer> counts = new HashMap<>();
    for (String s : stages) counts.put(s, 0);

    for (Job j : jobs) {
      counts.put(j.getStage(),
          counts.getOrDefault(j.getStage(), 0) + 1);
    }

    for (Map.Entry<String, Integer> e : counts.entrySet()) {
      if (e.getValue() == 0) {
        messages.add("stage `" + e.getKey() + "` has no jobs");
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
    Yaml yaml = new Yaml();
    Object loaded;

    try (FileInputStream in = new FileInputStream(file)) {
      loaded = yaml.load(in);
    } catch (Exception e) {
      return bad(file, "invalid YAML: " + e.getMessage());
    }

    if (loaded == null) {
      return bad(file, "empty YAML file (no content)");
    }

    Map<String, Object> root = asMap(loaded);
    if (root == null) {
      return bad(file, "top-level YAML must be a mapping (key-value pairs), not a list/value");
    }

    // ---- pipeline ----
    Map<String, Object> pipeline = asMap(root.get("pipeline"));
    if (pipeline == null) {
      return bad(file, "missing required `pipeline` section");
    }

    Object nameObj = pipeline.get("name");
    if (!(nameObj instanceof String) || ((String) nameObj).isBlank()) {
      return bad(file, "missing or invalid `pipeline.name` (expected non-empty String)");
    }
    String name = (String) nameObj;

    Object descObj = pipeline.get("description");
    if (descObj != null && !(descObj instanceof String)) {
      return bad(file, "invalid `pipeline.description` (expected String)");
    }
    String description = (descObj == null) ? null : (String) descObj;

    // ---- stages ----
    Object stagesObj = root.get("stages");
    if (stagesObj == null) {
      return bad(file, "missing required `stages` (expected list of stage names)");
    }

    List<Object> stagesRaw = asList(stagesObj);
    if (stagesRaw == null || stagesRaw.isEmpty()) {
      return bad(file, "`stages` must be a non-empty list of Strings");
    }

    List<String> stagesList = new ArrayList<>();
    for (Object s : stagesRaw) {
      if (!(s instanceof String) || ((String) s).isBlank()) {
        return bad(file, "invalid stage name in `stages` (expected non-empty String)");
      }
      stagesList.add((String) s);
    }

    Set<String> stagesSet = new HashSet<>(stagesList);

    // ---- jobs ----
    List<Job> jobs = new ArrayList<>();
    for (Map.Entry<String, Object> entry : root.entrySet()) {
      String key = entry.getKey();
      if (key.equals("pipeline") || key.equals("stages")) continue;

      if (!(entry.getValue() instanceof Map)) {
        return bad(file, "job `" + key + "` must be a mapping with keys: stage/image/script/needs");
      }
      @SuppressWarnings("unchecked")
      Map<String, Object> jobMap = (Map<String, Object>) entry.getValue();

      try {
        jobs.add(Job.fromYaml(key, jobMap));
      } catch (IllegalArgumentException ex) {
        return bad(file, "job `" + key + "`: " + ex.getMessage());
      }
    }

    PipelineConfig config = new PipelineConfig(stagesSet, name, description, jobs);
    config.verifyAndBuild();
    return config;
  }

  private static PipelineConfig bad(File file, String msg) {
    PipelineConfig pc = new PipelineConfig(new HashSet<>(), null, null, new ArrayList<>());
    pc.isValid = false;
    pc.messages.add(msg);
    return pc;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object o) { return (o instanceof Map) ? (Map<String, Object>) o : null; }

  @SuppressWarnings("unchecked")
  private static List<Object> asList(Object o) { return (o instanceof List) ? (List<Object>) o : null; }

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
