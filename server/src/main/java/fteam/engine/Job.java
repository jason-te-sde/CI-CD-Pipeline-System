package fteam.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class Job {

  private String name;
  private String stage;
  private List<String> needs;
  private String image;
  private List<String> scripts;

  private Job(Builder builder) {
    this.name = builder.name;
    this.stage = builder.stage;
    this.needs = builder.needs;
    this.image = builder.image;
    this.scripts = builder.scripts;
  }

  public static Job fromYaml(String jobName, Map<String, Object> jobMap) {

    String stage = (String) jobMap.get("stage");
    String image = (String) jobMap.get("image");

    // script: String or List<String>
    Object scriptObj = jobMap.get("script");
    List<String> script = new ArrayList<>();

    switch (scriptObj) {
      case String string -> script.add(string);
      case List<?> list -> {
        for (Object o : list) {
          script.add((String) o);
        }
      }     default -> {
      }
    }
    // needs: optional
    List<String> needs = new ArrayList<>();
    Object needsObj = jobMap.get("needs");
    if (needsObj instanceof List<?> list) {
      for (Object o : list) {
        needs.add((String) o);
      }
    }

    return new Job.Builder(jobName, stage, image, script)
        .needs(needs)
        .build();
  }

  public String getImage() {
    return this.image;
  }

  public String[] getScript() {
    return scripts.toArray(new String[0]);
  }
  public List<String> getScripts(){
    return this.scripts;
  }



  static class Builder {
    private String name;
    private String stage;
    private List<String> needs = null;
    private String image;
    private List<String> scripts;

    Builder(String name, String stage, String image, List<String> scripts) {
      this.name = name;
      this.stage = stage;
      this.image = image;
      this.scripts = scripts;
    }

    Builder name(String name) {
      this.name = name;
      return this;
    }

    Builder stage(String stage) {
      this.stage = stage;
      return this;
    }

    Builder image(String image) {
      this.image = image;
      return this;
    }

    Builder scripts(List<String> scripts) {
      this.scripts = scripts;
      return this;
    }

    Builder needs(List<String> needs) {
      this.needs = needs;
      return this;
    }

    Job build() {
      return new Job(this);
    }

  }
  public String getName() {
    return this.name;
  }

  public String getStage() {
    return this.stage;
  }
  public List<String> getNeeds() {
    return this.needs;
  }
  boolean excute() {
    return true;
  }
}
