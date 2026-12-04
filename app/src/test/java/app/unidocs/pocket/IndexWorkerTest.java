package app.unidocs.pocket;

import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.Test;

public class IndexWorkerTest {
    @Test public void yieldsToFileActionsInArrivalOrder()throws Exception{
        IndexWorker worker=new IndexWorker();
        CountDownLatch started=new CountDownLatch(1),ready=new CountDownLatch(1);
        List<String> events=Collections.synchronizedList(new ArrayList<>());
        try{
            Future<?> background=worker.submit(()->worker.maintenance(()->{
                started.countDown();
                try{ready.await();}catch(InterruptedException e){throw new AssertionError(e);}
                assertThrows(IndexWorker.YieldToUser.class,worker::yieldIfNeeded);
                events.add("checkpoint");
            }));
            assertTrue(started.await(5,TimeUnit.SECONDS));
            Future<?> completed=worker.submit(()->events.add("maintenance"));
            worker.user(()->events.add("import"));
            worker.user(()->events.add("export"));
            ready.countDown();background.get(5,TimeUnit.SECONDS);completed.get(5,TimeUnit.SECONDS);
            assertEquals(Arrays.asList("checkpoint","import","export","maintenance"),events);
        }finally{ready.countDown();worker.shutdownNow();}
    }
}
