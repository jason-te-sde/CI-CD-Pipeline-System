package fteam.engine;

import java.util.ArrayList;
import java.util.List;

public abstract class Worker implements Runnable{
    private final List<String> messages=new ArrayList<>();
    private boolean status=false;

    public void addMessage(String msg){
        this.messages.add(msg);
    }

    public List<String> getMessages(){
        return messages;
    }

    public void setWorkDone(){
        this.status=true;
    }

    public boolean isWorkDone(){
        return status;
    }
}
