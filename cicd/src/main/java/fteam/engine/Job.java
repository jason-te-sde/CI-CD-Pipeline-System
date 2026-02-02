package fteam.engine;

import java.util.List;

class Job {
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

  boolean excute() {
    return true;
  }
}
