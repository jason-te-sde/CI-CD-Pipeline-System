package fteam.engine;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.yaml.snakeyaml.Yaml;

public class PipelineConfig {
  private Set<String> stages;
  private String name;
  private String description;
  private List<Job> jobs;
  private List<Job> excutionSequence=new ArrayList<>();
  private List<String> msessages=new ArrayList<>();
  private boolean isValid;

  private PipelineConfig(Set<String> stages, String name, String description, List<Job> jobs){
    this.stages=stages;
    this.name=name;
    this.description=description;
    this.jobs=jobs;
  }

  private void verifyAndBuild(){
    // TODO: 
  }

  private void buildJobGraph(){
    // TODO: 
  }

  public boolean isvalidConfig(){
    return isValid;
  }

  public List<String> getVerificationMsg(){
    return msessages;
  }

  public static PipelineConfig fromFile(String path) {
    return null;
  }

  public static PipelineConfig fromFile(File file) throws FileNotFoundException {
    // TODO: 
    Yaml yaml = new Yaml();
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
