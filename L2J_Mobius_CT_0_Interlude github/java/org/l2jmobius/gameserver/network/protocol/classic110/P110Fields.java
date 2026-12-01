package org.l2jmobius.gameserver.network.protocol.classic110;

import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentHashMap;

/** Read-only access to exact native packet snapshots for protocol adapters. */
public final class P110Fields
{
 private static final ClassValue<ConcurrentHashMap<String,Field>> FIELDS=new ClassValue<>() {
  protected ConcurrentHashMap<String,Field> computeValue(Class<?> type){return new ConcurrentHashMap<>();}
 };
 private P110Fields(){}
 public static Object value(Object target,String name)
 {
  if(target==null)throw new IllegalArgumentException("Null packet for "+name);
  try {
   Field field=FIELDS.get(target.getClass()).computeIfAbsent(name,key->{
    for(Class<?> c=target.getClass();c!=null;c=c.getSuperclass())try {
     Field f=c.getDeclaredField(key);f.setAccessible(true);return f;
    }catch(NoSuchFieldException missing){}
    throw new IllegalArgumentException("Missing native field "+target.getClass().getName()+"."+key);
   });
   return field.get(target);
  }catch(IllegalAccessException error){throw new IllegalStateException(error);}
 }
 public static int intValue(Object target,String name){return ((Number)value(target,name)).intValue();}
 public static long longValue(Object target,String name){return ((Number)value(target,name)).longValue();}
 public static double doubleValue(Object target,String name){return ((Number)value(target,name)).doubleValue();}
 public static boolean boolValue(Object target,String name){return (Boolean)value(target,name);}
}
