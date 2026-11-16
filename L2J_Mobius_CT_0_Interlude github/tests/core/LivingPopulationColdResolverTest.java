package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Actual tick/bot resolution with fixed inputs, recording DAO and no server database. */
public class LivingPopulationColdResolverTest
{
	private static final long NOW = 1_800_000_000_000L;
	@SuppressWarnings("unchecked")
	private static <T> T configured(T original, Map<String, Object> changes) throws Exception
	{
		var parts = original.getClass().getRecordComponents(); Class<?>[] types = new Class<?>[parts.length]; Object[] values = new Object[parts.length];
		for (int i=0; i<parts.length; i++) { types[i]=parts[i].getType(); values[i]=changes.containsKey(parts[i].getName()) ? changes.get(parts[i].getName()) : parts[i].getAccessor().invoke(original); }
		return (T) original.getClass().getDeclaredConstructor(types).newInstance(values);
	}
	private static Manager fresh(String name, int batch, boolean economy) throws Exception
	{
		Manager manager = manager(Path.of(System.getProperty("lw.test.root")).resolve(name)); freezeTime(NOW); EconomyLedger.get().clear();
		set(manager, "_config", configured((LivingPopulationConfig) get(manager, "_config"), Map.of("resolveBatch", batch, "directorEnabled", false, "economyEnabled", economy)));
		set(manager, "_nextBirthAt", Long.MAX_VALUE); set(manager, "_lossTableLoaded", true); set(manager, "_random", new Random(23));
		manager.setColdOlympiad(false); manager.setHotOlympiad(false); ColdHeroes.setEnabled(false);
		return manager;
	}
	private static ColdBot due(long id)
	{
		ColdBot bot = bot(id); bot.setLastResolvedAt(NOW-60_000L); bot.setNextResolveAt(0L); bot.setRewardClaimed(true); return bot;
	}
	private static String state(ColdBot bot)
	{
		return bot.getId()+":"+bot.getLevel()+":"+bot.getExpIntoLevel()+":"+bot.getAdena()+":"+bot.getSoulshots()+":"+bot.getPotions()+":"+bot.getActivity()+":"+bot.getLastResolvedAt()+":"+bot.getNextResolveAt();
	}
	private static void fairness() throws Exception
	{
		Manager manager = fresh("fairness",2,true); List<Long> saved = new ArrayList<>();
		for(long id=1; id<=5; id++) { bots(manager).add(due(id)); }
		set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot bot) { check(bot.getUpdatedAt()==NOW && bot.getLastResolvedAt()==NOW,"timestamp and last resolution before DAO"); saved.add(bot.getId()); return true; } });
		call(manager,"resolveTick"); check(saved.equals(List.of(1L,2L)),"batch limit first tick");
		call(manager,"resolveTick"); check(saved.equals(List.of(1L,2L,3L,4L)),"round robin next tick");
		call(manager,"resolveTick"); check(saved.equals(List.of(1L,2L,3L,4L,5L)),"larger population advances without starving tail");
		check((Integer)get(manager,"_resolveCursor")==4,"cursor retains original examined position");
		for(ColdBot bot:bots(manager)) { check(bot.getNextResolveAt()==NOW+((LivingPopulationConfig)get(manager,"_config")).resolveIntervalMs(),"same next interval"); System.out.println("OBS:resolver-fair:"+state(bot)); }
	}
	private static void skipsAndFailure() throws Exception
	{
		Manager manager = fresh("failure",2,true); List<Long> attempted = new ArrayList<>();
		for(long id=1; id<=5; id++) { bots(manager).add(due(id)); }
		bots(manager).get(1).setHotLock(true); bots(manager).get(2).setNextResolveAt(NOW+1);
		set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot bot) { attempted.add(bot.getId()); if(bot.getId()==1) { throw new IllegalStateException("injected one-row failure"); } return true; } });
		call(manager,"resolveTick"); check(attempted.equals(List.of(1L,4L)),"failure consumes one budget slot; hot/not-due skipped; next eligible advances");
		check(bots(manager).getFirst().getNextResolveAt()>NOW,"failed row retries at original interval");
		check(((java.util.Set<?>)get(manager,"_failedBots")).equals(java.util.Set.of(1L)),"failed id tracked once");
		check(bots(manager).get(1).getLastResolvedAt()==NOW-60_000L && bots(manager).get(2).getLastResolvedAt()==NOW-60_000L,"skipped rows untouched");
		call(manager,"resolveTick"); check(attempted.equals(List.of(1L,4L,5L)),"failure does not starve remaining row next tick");
		System.out.println("OBS:resolver-failure:"+attempted+":"+get(manager,"_resolveCursor"));
	}
	private static void modelsAndEconomy() throws Exception
	{
		for(int model:new int[]{2,4}) { for(boolean economy:new boolean[]{false,true}) {
			Manager manager=fresh("model-"+model+"-"+economy,1,economy); manager.setColdModel(model); ColdBot bot=due(1); bot.setAdena(0); bot.setSoulshots(0); bot.setPotions(0); bots(manager).add(bot);
			final int[] saves={0}; set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot value) { saves[0]++; return true; } }); call(manager,"resolveTick");
			check(saves[0]==1 && bot.getLastResolvedAt()==NOW,"model/economy combination resolves and saves once");
			check(bot.getAdena()>=0 && bot.getSoulshots()>=0 && bot.getPotions()>=0,"supply shortage never produces negative holdings");
			if(!economy) { check(bot.getAdena()==0 && bot.getSoulshots()==0,"disabled economy retains holdings"); }
			System.out.println("OBS:resolver-model:"+model+":"+economy+":"+state(bot));
		} }
	}
	private static void closing() throws Exception
	{
		Manager manager=fresh("closing",3,true); bots(manager).addAll(List.of(due(1),due(2),due(3))); List<Long> saved=new ArrayList<>();
		set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot bot) { saved.add(bot.getId()); try { set(manager,"_closing",true); } catch(Exception e) { throw new AssertionError(e); } return true; } });
		call(manager,"resolveTick"); check(saved.equals(List.of(1L)) && (Integer)get(manager,"_resolveCursor")==1,"closing during work preserves next bot and cursor");
		check(bots(manager).get(1).getLastResolvedAt()==NOW-60_000L,"pending rows remain for restart");
		call(manager,"resolveTick"); check(saved.size()==1,"closing loop resolves no additional bot");
		System.out.println("OBS:resolver-closing:"+saved);
	}
	private static void nonHuntingTravel() throws Exception
	{
		for(int model:new int[]{2,4}) { for(String activity:List.of(ColdLife.RESTING,ColdLife.DEAD)) {
			Manager manager=fresh("travel-"+model+"-"+activity,1,true); manager.setColdModel(model); LivingClock.setSpeed(1);
			set(manager,"_travel",true); set(manager,"_gear",null); set(manager,"_storage",null); set(manager,"_merchant",null);
			set(manager,"_travelConfig",configured(TravelConfig.defaults(),Map.of("skillTraining",false,"gearSlots",false,"classChanges",false,"dropIncome",false,"afkChancePercent",0,"deathsPerHour",0.0)));
			ColdBot bot=due(1); bot.setActivity(activity); bot.setLeg(TravelLeg.stay(new ZoneCatalog.Point(0,0,0),NOW,60_000)); bot.setKillRate(7.0); bot.setShotsPerKill(3.0); bot.setPotionRate(2.0); bot.setPotionUse(1.0); bot.setIncomeRate(20.0); bots(manager).add(bot);
			field(ColdBot.class,"_smoothRates").setBoolean(null,true); final int[] saves={0}; set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot value) { saves[0]++; return true; } });
			call(manager,"resolveTick"); check(saves[0]==1 && bot.getActivity().equals(activity),"pending rest/death travel span stays held and saves");
			check(bot.getExpIntoLevel()==0,"non-hunting travel earns no hunting experience");
			if(model==4) { check(bot.getKillRate()==7.0 && bot.getShotsPerKill()==3.0 && bot.getPotionRate()==2.0 && bot.getPotionUse()==1.0 && bot.getIncomeRate()==20.0,"model 4 restores all smooth rates after non-hunting economy work"); }
			System.out.println("OBS:resolver-travel:"+model+":"+activity+":"+state(bot)+":"+bot.getKillRate()+":"+bot.getShotsPerKill()+":"+bot.getIncomeRate());
		} }
	}
	private static void batchEdges() throws Exception
	{
		Manager manager=fresh("empty",0,true); final List<Long> saves=new ArrayList<>(); set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot bot) { saves.add(bot.getId()); return true; } });
		call(manager,"resolveTick"); check(saves.isEmpty() && (Integer)get(manager,"_resolveCursor")==0,"empty batch keeps zero cursor without modulo failure");
		bots(manager).addAll(List.of(due(1),due(2))); call(manager,"resolveTick"); check(saves.equals(List.of(1L)),"configured zero batch retains minimum-one budget");
		Manager failures=fresh("all-failures",2,true); for(long id=1;id<=3;id++) { bots(failures).add(due(id)); }
		List<Long> attempted=new ArrayList<>(); final int[] warnings={0}; java.util.logging.Handler capture=new java.util.logging.Handler() { @Override public void publish(java.util.logging.LogRecord record) { if(record.getMessage().contains("its resolve failed")) { warnings[0]++; } } @Override public void flush() { } @Override public void close() { } };
		java.util.logging.Logger logger=java.util.logging.Logger.getLogger(LivingPopulationManager.class.getName()); logger.addHandler(capture);
		try
		{
			set(failures,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot bot) { attempted.add(bot.getId()); throw new IllegalStateException("injected repeated row failure"); } });
			call(failures,"resolveTick"); check(attempted.equals(List.of(1L,2L)) && (Integer)get(failures,"_resolveCursor")==2,"failing run stops at budget and advances cursor");
			check(bots(failures).get(2).getLastResolvedAt()==NOW-60_000L && warnings[0]==2,"unreached failed-run tail untouched and one warning per reached id");
			ColdBot first=bots(failures).getFirst(); bots(failures).clear(); bots(failures).add(first); first.setNextResolveAt(0L); call(failures,"resolveTick");
			check(attempted.equals(List.of(1L,2L,1L)) && warnings[0]==2,"same failed id retries without duplicate failure warning");
		}
		finally { logger.removeHandler(capture); }
		System.out.println("OBS:resolver-batch-edges:"+saves+":"+attempted+":warnings="+warnings[0]);
	}
	private static void townTrip() throws Exception
	{
		Manager manager=fresh("town-trip",1,true); manager.setColdModel(2); set(manager,"_travel",true); set(manager,"_gear",null); set(manager,"_storage",null); set(manager,"_merchant",null); set(manager,"_kitPrices",new long[6]);
		set(manager,"_config",configured((LivingPopulationConfig)get(manager,"_config"),Map.of("resolveIntervalMs",1000L)));
		set(manager,"_catalog",ZoneCatalog.parse("<zones><town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town><zone name=\"Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/></zone></zones>"));
		set(manager,"_travelConfig",configured(TravelConfig.defaults(),Map.ofEntries(Map.entry("moveSpeed",100.0),Map.entry("escapeCastMs",20_000L),Map.entry("errandStopMs",10_000L),Map.entry("potionStock",5),Map.entry("escapeStock",2),Map.entry("afkChancePercent",0),Map.entry("classChanges",false),Map.entry("skillTraining",false),Map.entry("gearSlots",false),Map.entry("dropIncome",false),Map.entry("deathsPerHour",0.0),Map.entry("restEveryMs",0L),Map.entry("reserveFloor",0L),Map.entry("reservePerLevel",0L),Map.entry("reserveFraction",0.0))));
		int potion=LivingSupplies.potionIdFor(15);
		for(int id:new int[]{potion,LivingSupplies.SCROLL_OF_ESCAPE,LivingSupplies.shotIdFor(0,10)}) { var item=allocate(org.l2jmobius.gameserver.model.item.EtcItem.class); set(item,"_itemId",id); set(item,"_referencePrice",id==potion?90:400); org.l2jmobius.gameserver.data.xml.ItemData.items.put(id,item); }
		ColdBot bot=due(1); bot.setLevel(15); bot.setZone("Woods"); bot.setX(5000); bot.setAdena(20_000); bot.setSoulshots(5000); bot.setPotions(0); bot.setEscapes(1); bot.setGearTier(1); bot.setLastResolvedAt(NOW); bots(manager).add(bot);
		List<String> phases=new ArrayList<>(); set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot value) { phases.add(value.getActivity()); return true; } });
		call(manager,"resolveTick"); check(bot.getActivity().equals(ColdLife.ESCAPING) && bot.getEscapes()==0,"resolver starts town trip using one scroll");
		freezeTime(NOW+10_000L); call(manager,"resolveTick"); check(bot.getActivity().equals(ColdLife.ESCAPING) && bot.getX()==5000,"resolver preserves casting position before arrival");
		freezeTime(NOW+20_000L); call(manager,"resolveTick"); check(bot.getActivity().equals(ColdLife.IN_TOWN) && bot.getX()==0,"resolver reaches actual town at cast boundary");
		long errands=bot.getLeg().endAt(); freezeTime(errands); call(manager,"resolveTick");
		check(bot.getPotions()==5 && bot.getEscapes()==2 && bot.getAdena()<20_000,"resolver buys supplies and pays exact existing planner costs");
		check(bot.getActivity().equals(ColdLife.TO_ZONE) && bot.getTown()==null && bot.getZone().equals("Woods"),"resolver begins return to same hunting zone");
		long arrival=bot.getLeg().endAt(); freezeTime(arrival); call(manager,"resolveTick");
		check(bot.getActivity().equals(ColdLife.HUNTING) && bot.getLeg()==null && bot.getX()==5000,"resolver completes full town trip and returns to hunting");
		check(phases.equals(List.of(ColdLife.ESCAPING,ColdLife.ESCAPING,ColdLife.IN_TOWN,ColdLife.TO_ZONE,ColdLife.HUNTING)),"each full-trip transition persisted in original order");
		System.out.println("OBS:resolver-town:"+phases+":"+bot.getAdena()+":"+bot.getPotions()+":"+bot.getEscapes());
	}
	private static void partyAndCrowd() throws Exception
	{
		Manager manager=fresh("party-pass",10,true); List<Long> saved=new ArrayList<>();
		set(manager,"_dao",new ColdBotDao() { @Override public boolean update(ColdBot bot) { saved.add(bot.getId()); return true; } });
		for(long id=1;id<=3;id++) { ColdBot bot=due(id); bot.setZone("Woods"); bot.setWantsParty(true); bots(manager).add(bot); }
		set(manager,"_catalog",ZoneCatalog.parse("<zones><zone name=\"Woods\" minLevel=\"10\" maxLevel=\"30\"><spot x=\"0\" y=\"0\" z=\"0\"/></zone></zones>"));
		var tick=LivingPopulationManager.class.getDeclaredMethod("partyTick",long.class); tick.setAccessible(true); tick.invoke(manager,NOW);
		check(bots(manager).stream().allMatch(b->b.getParty()==0) && (Long)get(manager,"_nextParty")==1L,"baseline first allocation uses zero sentinel and consumes first id");
		saved.clear(); tick.invoke(manager,NOW+1);
		long party=bots(manager).getFirst().getParty();
		check(party!=0 && bots(manager).stream().allMatch(b->b.getParty()==party),"actual cold party pass forms matching hunters");
		check(new java.util.HashSet<>(saved).equals(java.util.Set.of(1L,2L,3L)),"party pass saves each changed cold member");
		check(((Map<?,?>)get(manager,"_partyMembers")).size()==1,"party pass publishes one live membership group");
		check((Long)get(manager,"_nextParty")==party+1,"party id advances exactly once");
		set(manager,"_realParties",configured(BotParties.Params.defaults(),Map.of("enabled",false))); saved.clear(); tick.invoke(manager,NOW+1);
		check(bots(manager).stream().allMatch(b->b.getParty()==0),"disabled parties release existing members");
		check(((Map<?,?>)get(manager,"_partyMembers")).isEmpty() && saved.size()==3,"released memberships publish and persist");
		var crowd=LivingPopulationManager.class.getDeclaredMethod("crowdTick",long.class);crowd.setAccessible(true);set(manager,"_tickOccupancy",null);Object seekers=get(manager,"_seekers");crowd.invoke(manager,NOW);
		check(get(manager,"_seekers")==seekers,"no occupancy retains existing crowd seekers");
		System.out.println("OBS:resolver-party:"+party+":"+saved.size()+":released");
	}
	public static void main(String[] args) throws Exception
	{
		fairness(); skipsAndFailure(); modelsAndEconomy(); closing(); nonHuntingTravel(); batchEdges(); townTrip(); partyAndCrowd();
		System.out.println("Cold resolver: "+checks+" checks passed");
	}
}
