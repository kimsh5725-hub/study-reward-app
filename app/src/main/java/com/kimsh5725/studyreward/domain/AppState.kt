package com.kimsh5725.studyreward.domain
import java.security.MessageDigest
data class ChildProfile(val id:String,val name:String,val gradeLabel:String,val level:Int,val colorName:String,
 val baseRemainingSec:Int,val childWideBonusSec:Int,val childDeviceBonusSec:Int)
data class DeviceProfile(val id:String,val name:String,val deviceType:String,val childIds:List<String>,val bonusRemainingSec:Int,val bonusAutoDrawForPersonal:Boolean=true){
 val isShared get()=childIds.size>=2
}
object TimePools{
 // Child's own time: base + unified bonus. Device temporary-open time
 // only opens that device and is never part of the child's total
 // (user decision 2026-12-23, superseding the gauge-includes-device rule).
 fun personalRemainingSec(child:ChildProfile):Int=
  (child.baseRemainingSec+child.childWideBonusSec+child.childDeviceBonusSec).coerceAtLeast(0)
 fun deviceOpenRemainingSec(device:DeviceProfile):Int=
  if(device.isShared||device.bonusAutoDrawForPersonal)device.bonusRemainingSec.coerceAtLeast(0) else 0
 // Unlock/route decisions may use personal + device-open.
 fun usableRemainingSec(child:ChildProfile,device:DeviceProfile):Int=
  personalRemainingSec(child)+deviceOpenRemainingSec(device)
 fun totalRemainingSec(child:ChildProfile,device:DeviceProfile):Int=personalRemainingSec(child)
 fun format(sec:Int):String{val s=sec.coerceAtLeast(0);val h=s/3600;val m=(s%3600)/60;val r=s%60;return when{h>0->"${h}시간 ${m}분 ${r}초";m>0->"${m}분 ${r}초";else->"${r}초"}}
}
object SampleFamily{
 val children=listOf(
  ChildProfile("child-1","민서","초2",3,"coral",25*60,10*60,0),
  ChildProfile("child-2","서연","초1",1,"mint",20*60,5*60,0))
 val devices=listOf(
  DeviceProfile("device-phone","민서 폰","phone",listOf("child-1"),0),
  DeviceProfile("device-tablet","거실 태블릿","tablet",listOf("child-1","child-2"),30*60))
}
object ParentPin{
 fun hash(pin:String,salt:String):String=MessageDigest.getInstance("SHA-256")
  .digest("$salt:$pin".toByteArray()).joinToString(""){"%02x".format(it)}
 fun isValidFormat(pin:String)=pin.length==6&&pin.all{it.isDigit()}
}
enum class Route{S01,P02,C00,C01,C05}
object Router{
 fun route(hasFamily:Boolean,parentSession:Boolean,device:DeviceProfile?,child:ChildProfile?,testMode:Boolean,lastRole:String?):Route{
  if(testMode&&lastRole=="parent")return Route.P02
  if(testMode&&lastRole=="child")return if(device?.isShared==true)Route.C00 else Route.C01
  if(parentSession)return if(hasFamily)Route.P02 else Route.S01
  if(device==null||child==null)return Route.S01
  if(device.isShared)return Route.C00
  return if(TimePools.usableRemainingSec(child,device)>0)Route.C01 else Route.C05
 }
}