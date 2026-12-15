/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

import java.lang.management.*;
import java.io.*;

class Driver {
  public static void main(String[] argv) throws Exception {
    var mem = ManagementFactory.getMemoryPoolMXBeans().stream()
        .filter(p -> p.getType()==MemoryType.HEAP).toList();
    var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    var console = System.out;
    var input = new BufferedReader(new InputStreamReader(System.in));
    System.setOut(System.err);
    console.println("ready");
    for (String line; (line=input.readLine())!=null;) {
      System.gc();
      mem.forEach(MemoryPoolMXBean::resetPeakUsage);
      long before=threads.getTotalThreadAllocatedBytes(), start=System.nanoTime();
      String status;
      try {
        status=dotty.tools.dotc.Main.process(line.split("\t")).hasErrors() ? "error" : "ok";
      } catch (Throwable e) {
        e.printStackTrace();
        status=e.getClass().getSimpleName();
      }
      long ns=System.nanoTime()-start;
      long allocated=threads.getTotalThreadAllocatedBytes()-before;
      long peak=mem.stream().mapToLong(p -> p.getPeakUsage().getUsed()).sum();
      console.println(status+","+ns/1000000+","+allocated/1048576+","+peak/1048576);
      if (!status.equals("ok")) return;
    }
  }
}
