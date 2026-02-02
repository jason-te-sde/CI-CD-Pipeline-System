package fteam.engine;

public class CICDEngine {
  private PipelineConfig config;

  public CICDEngine(PipelineConfig config) {
    this.config = config;
  }

  public String getVerificationMsg() {
    return "";
  }
}
