package com.kimsh5725.studyreward.domain
import org.junit.Assert.*
import org.junit.Test
class AppStateTest{
 @Test fun childTotalExcludesDeviceOpenPool(){
  val child=SampleFamily.children[0];val tablet=SampleFamily.devices[1]
  assertEquals(35*60,TimePools.totalRemainingSec(child,tablet)) //25+10, device 30 separate
  assertEquals(30*60,TimePools.deviceOpenRemainingSec(tablet))
  assertEquals(65*60,TimePools.usableRemainingSec(child,tablet))
 }
 @Test fun personalDeviceOpenOnlyWhenAutoDraw(){
  val child=SampleFamily.children[0]
  val off=DeviceProfile("d","폰","phone",listOf(child.id),30*60,false)
  assertEquals(35*60,TimePools.totalRemainingSec(child,off))
  assertEquals(35*60,TimePools.usableRemainingSec(child,off))
  assertEquals(65*60,TimePools.usableRemainingSec(child,off.copy(bonusAutoDrawForPersonal=true)))
 }
 @Test fun formatShowsSeconds(){
  assertEquals("0초",TimePools.format(0))
  assertEquals("45초",TimePools.format(45))
  assertEquals("2분 3초",TimePools.format(123))
  assertEquals("1시간 2분 3초",TimePools.format(3723))
 }
 @Test fun pinHashAndFormat(){
  assertTrue(ParentPin.isValidFormat("123456"));assertFalse(ParentPin.isValidFormat("12345"))
  assertEquals(ParentPin.hash("123456","s"),ParentPin.hash("123456","s"))
  assertNotEquals(ParentPin.hash("123456","s"),ParentPin.hash("123457","s"))
 }
 @Test fun routing(){
  assertEquals(Route.S01,Router.route(false,false,null,null,false,null))
  assertEquals(Route.C00,Router.route(true,false,SampleFamily.devices[1],SampleFamily.children[0],false,null))
  assertEquals(Route.P02,Router.route(true,false,null,null,true,"parent"))
 }
}