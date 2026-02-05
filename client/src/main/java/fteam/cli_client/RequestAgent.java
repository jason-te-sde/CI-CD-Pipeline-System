package fteam.cli_client;

import java.util.ArrayList;
import java.util.List;

import fteam.engine.WorkerManager;



public class RequestAgent {
    public static final List<String> MESSAGES=new ArrayList<>();

    public static void requestVerifyWorker(String content){
        int id=WorkerManager.getVerifyWorker(content);
        while(!WorkerManager.getWorkerStatus(id)){
            // TODO: add something for the waiting
        }
        setMessages(WorkerManager.getWorkerMessages(id));
    }

    public static void requestDryrunWorker(String content){
        int id=WorkerManager.getDryrunWorker(content);
        while(!WorkerManager.getWorkerStatus(id)){
            // TODO: add something for the waiting
        }
        setMessages(WorkerManager.getWorkerMessages(id));
    }

    private static void setMessages(List<String> messages){
        MESSAGES.addAll(messages);
    }
}
