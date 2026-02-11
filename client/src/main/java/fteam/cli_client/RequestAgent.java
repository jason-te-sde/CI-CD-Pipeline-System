package fteam.cli_client;

import java.util.ArrayList;
import java.util.List;

import fteam.engine.WorkerManager;



public class RequestAgent {
    public static final List<String> MESSAGES=new ArrayList<>();

    public static void requestVerifyWorker(String content){
        WorkerManager manager=new WorkerManager();
        int id=manager.getVerifyWorker(content);
        while(!manager.getWorkerStatus(id)){
            // TODO: add something for the waiting
        }
        setMessages(manager.getWorkerMessages(id));
        manager.removeWorker(id);
    }

    public static void requestDryrunWorker(String content){
        WorkerManager manager=new WorkerManager();
        int id=manager.getDryrunWorker(content);
        while(!manager.getWorkerStatus(id)){
            // TODO: add something for the waiting
        }
        setMessages(manager.getWorkerMessages(id));
        manager.removeWorker(id);
    }

    public static void requestRunWorker(String content, String branch, String commit){
        
    }

    private static void setMessages(List<String> messages){
        MESSAGES.addAll(messages);
    }
}
