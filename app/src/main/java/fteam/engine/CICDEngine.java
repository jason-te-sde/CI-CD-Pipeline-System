package fteam.engine;

import java.util.ArrayList;
import java.util.List;

public class CICDEngine {
  private PipelineConfig config;

  public CICDEngine(PipelineConfig config) {
    this.config = config;
  }

  public List<String> getVerificationMsg() {
    List<String> messages=this.config.getVerificationMsg();
    if(messages.isEmpty()){
      return new ArrayList<>(List.of("This is a valid configuration."));
    }
    return messages;
  }

  public boolean verifyConfig(){
    return this.config.isvalidConfig();
  }
}
