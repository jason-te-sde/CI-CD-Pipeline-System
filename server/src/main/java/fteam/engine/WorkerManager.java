package fteam.engine;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class WorkerManager {
    private final static Map<Integer, Worker> WORKERS=new HashMap<>();

    public static int getVerifyWorker(String content){
        
        Worker verifyWorker=VerifyWorker.fromFileString(content);
        Integer id=(verifyWorker.toString()+Instant.now().toString()).hashCode();
        new Thread(verifyWorker).start();
        WORKERS.put(id, verifyWorker);
        return id;
    }

    public static boolean getWorkerStatus(int id){
        return WORKERS.get(id).isWorkDone();
    }

    public static List<String> getWorkerMessages(int id){
        return WORKERS.get(id).getMessages();
    }
}
