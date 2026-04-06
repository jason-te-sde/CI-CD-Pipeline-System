package fteam.engine;

import io.prometheus.client.CollectorRegistry;
import io.prometheus.client.Counter;
import io.prometheus.client.Histogram;
import io.prometheus.client.hotspot.DefaultExports;

public final class MetricsRegistry {

  private static final MetricsRegistry INSTANCE = new MetricsRegistry();

  public static MetricsRegistry getInstance() {
    return INSTANCE;
  }

  private final CollectorRegistry registry;

  private final Counter pipelineRunsTotal;
  private final Histogram pipelineDurationSeconds;
  private final Histogram stageDurationSeconds;
  private final Histogram jobDurationSeconds;
  private final Counter jobRunsTotal;

  private MetricsRegistry() {
    this.registry = CollectorRegistry.defaultRegistry;
    DefaultExports.initialize();

    pipelineRunsTotal = Counter.build()
        .name("cicd_pipeline_runs_total")
        .help("Total number of pipeline runs")
        .labelNames("pipeline", "status")
        .register(registry);

    pipelineDurationSeconds = Histogram.build()
        .name("cicd_pipeline_duration_seconds")
        .help("Pipeline execution duration in seconds")
        .labelNames("pipeline")
        .buckets(1, 5, 10, 30, 60, 120, 300, 600)
        .register(registry);

    stageDurationSeconds = Histogram.build()
        .name("cicd_stage_duration_seconds")
        .help("Stage execution duration in seconds")
        .labelNames("pipeline", "stage")
        .buckets(1, 5, 10, 30, 60, 120, 300)
        .register(registry);

    jobDurationSeconds = Histogram.build()
        .name("cicd_job_duration_seconds")
        .help("Job execution duration in seconds")
        .labelNames("pipeline", "stage", "job")
        .buckets(0.5, 1, 5, 10, 30, 60, 120)
        .register(registry);

    jobRunsTotal = Counter.build()
        .name("cicd_job_runs_total")
        .help("Total number of job runs")
        .labelNames("pipeline", "stage", "job", "status")
        .register(registry);
  }

  public CollectorRegistry getRegistry() {
    return registry;
  }

  public void recordPipelineRun(String pipeline, String status, double durationSeconds) {
    pipelineRunsTotal.labels(pipeline, status).inc();
    pipelineDurationSeconds.labels(pipeline).observe(durationSeconds);
  }

  public void recordStageDuration(String pipeline, String stage, double durationSeconds) {
    stageDurationSeconds.labels(pipeline, stage).observe(durationSeconds);
  }

  public void recordJobRun(String pipeline, String stage, String job,
      String status, double durationSeconds) {
    jobRunsTotal.labels(pipeline, stage, job, status).inc();
    jobDurationSeconds.labels(pipeline, stage, job).observe(durationSeconds);
  }
}
