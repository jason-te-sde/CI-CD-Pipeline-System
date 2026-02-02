package fteam.engine;

public class CICDEngine {
  private PipelineConfig config;

  public CICDEngine(PipelineConfig config) {
    this.config = config;
  }

  public String getVerificationMsg() {
    try {
        config.build();
    } catch (InvalidConfigException e) {
      return e.getMessage();
    }
    return config.getName()+" -> This configuration file is valid.";
  }

  public boolean verifyConfig(){
    try {
        config.build();
    } catch (InvalidConfigException e) {
      return false;
    }
    return true;
  }
}
