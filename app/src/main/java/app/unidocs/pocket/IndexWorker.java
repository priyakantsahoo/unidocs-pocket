package app.unidocs.pocket;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** One writer. User requests run ahead of queued maintenance, in arrival order. */
final class IndexWorker extends ThreadPoolExecutor {
    private final AtomicLong sequence=new AtomicLong();
    private final ThreadLocal<Boolean> interruptible=new ThreadLocal<>();
    IndexWorker(){super(1,1,0L,TimeUnit.MILLISECONDS,new PriorityBlockingQueue<Runnable>());}
    private static final class Entry implements Runnable,Comparable<Entry>{
        final Runnable task;final boolean user;final long sequence;
        Entry(Runnable task,boolean user,long sequence){this.task=task;this.user=user;this.sequence=sequence;}
        public void run(){task.run();}
        public int compareTo(Entry other){
            int priority=Boolean.compare(other.user,user);
            return priority==0?Long.compare(sequence,other.sequence):priority;
        }
    }
    @Override public void execute(Runnable work){super.execute(new Entry(work,false,sequence.incrementAndGet()));}
    void user(Runnable work){super.execute(new Entry(work,true,sequence.incrementAndGet()));}
    void maintenance(Runnable work){
        interruptible.set(true);
        try{work.run();}finally{interruptible.remove();}
    }
    void yieldIfNeeded(){
        if(Boolean.TRUE.equals(interruptible.get())){
            Entry next=(Entry)getQueue().peek();
            if(next!=null&&next.user)throw new YieldToUser();
        }
    }
    static final class YieldToUser extends CancellationException {}
}
