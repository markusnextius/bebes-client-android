package net.bebes.protocol.client;
import static net.bebes.protocol.client.RecoveryPolicy.Action.*;
public final class RecoveryTest {
    static void eq(Object actual,Object expected){if(!expected.equals(actual))throw new AssertionError(actual+" vs "+expected);}
    public static void main(String[] argv){
        for(boolean auto:new boolean[]{false,true})for(boolean guard:new boolean[]{false,true})
            for(boolean fatal:new boolean[]{false,true})eq(RecoveryPolicy.afterLoss(false,auto,guard,fatal),STOP);
        eq(RecoveryPolicy.afterLoss(true,true,true,false),GUARDED_RETRY);
        eq(RecoveryPolicy.afterLoss(true,true,false,false),RETRY);
        eq(RecoveryPolicy.afterLoss(true,false,true,false),HOLD);
        eq(RecoveryPolicy.afterLoss(true,false,false,false),STOP);
        eq(RecoveryPolicy.afterLoss(true,true,true,true),HOLD);
        eq(RecoveryPolicy.afterLoss(true,true,false,true),STOP);
        eq(RecoveryPolicy.retryDelay(1),1000L);eq(RecoveryPolicy.retryDelay(4),8000L);eq(RecoveryPolicy.retryDelay(100),30000L);
        eq(RecoveryPolicy.retryDelay(4,false),8000L);
        eq(RecoveryPolicy.retryDelay(1,true),1000L);
        eq(RecoveryPolicy.retryDelay(6,true),2000L);
        eq(RecoveryPolicy.retryDelay(8,true),30000L);
        if(RecoveryPolicy.networkScore(12,0)<=RecoveryPolicy.networkScore(11,0))throw new AssertionError("Initial Wi-Fi preference");
        if(RecoveryPolicy.networkScore(12,1)>=RecoveryPolicy.networkScore(11,0))throw new AssertionError("Retry must try available cellular");
        if(RecoveryPolicy.networkScore(12,1)<=RecoveryPolicy.networkScore(11,1))throw new AssertionError("Retry both failed networks fairly");
        eq(ClientPrefs.cidr("10.24.2.91/16"),"10.24.0.0/16");eq(ClientPrefs.cidr("192.0.2.7"),"192.0.2.7/32");
        eq(ClientPrefs.cidr("255.255.255.255/0"),"0.0.0.0/0");eq(ClientPrefs.cidr("255.255.255.255/31"),"255.255.255.254/31");
        for(String s:new String[]{"256.0.0.0","site.example","::1","1.2.3.4/33","10.0.0.1/","01.2.3.4"})
            try{ClientPrefs.cidr(s);throw new AssertionError(s);}catch(IllegalArgumentException expected){}
        System.out.println("Recovery, manual stop and IP route regression checks passed.");
    }
}
