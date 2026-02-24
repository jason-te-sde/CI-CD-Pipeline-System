package fteam.engine;

import com.mongodb.client.*;
import com.mongodb.client.model.*;
import org.bson.Document;

import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

public class DataStoreAgent {

  private static final DataStoreAgent INSTANCE = new DataStoreAgent();
  public static DataStoreAgent getInstance() { return INSTANCE; }

  private final MongoClient client;
  private final MongoDatabase db;

  private final MongoCollection<Document> runs;
  private final MongoCollection<Document> stages;
  private final MongoCollection<Document> jobs;
  private final MongoCollection<Document> counters;

  private DataStoreAgent() {

    String uri = System.getenv().getOrDefault("MONGO_URI", "mongodb://localhost:27017");
    String dbName = System.getenv().getOrDefault("MONGO_DB", "cicd");

    this.client = MongoClients.create(uri);
    this.db = client.getDatabase(dbName);

    this.runs = db.getCollection("pipeline_runs");
    this.stages = db.getCollection("stage_runs");
    this.jobs = db.getCollection("job_runs");
    this.counters = db.getCollection("counters");
  }


}