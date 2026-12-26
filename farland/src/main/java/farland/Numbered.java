package farland;

import java.util.concurrent.atomic.AtomicInteger;

/** On every block: a number of its own, so that "one of these?" is one look at a table. */
public interface Numbered {
   AtomicInteger NEXT = new AtomicInteger();

   int farland$number();
}
