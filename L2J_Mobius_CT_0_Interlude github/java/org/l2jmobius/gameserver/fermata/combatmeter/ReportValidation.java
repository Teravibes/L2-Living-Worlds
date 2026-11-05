package org.l2jmobius.gameserver.fermata.combatmeter;

import static org.l2jmobius.gameserver.fermata.combatmeter.ReportInput.*;
import static org.l2jmobius.gameserver.fermata.combatmeter.ReportInput.JsonToken.*;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Matches measurement-v2 conservation, causal-origin and reference rules. Only bounded actor/ability indexes
 * survive a streaming pass; detail tuples, graph samples and recaps are validated then discarded.
 * This proves internal consistency, never that a player-authored report is a server attestation. */
final class ReportValidation
{
	record Validated(byte[] digest, byte[] server)
	{
	}
	
	static final String[] ROLES = {"Member", "Owned", "Hostile", "Unknown"};
	static final String[] CATEGORIES = {"Damage", "Healing", "Regeneration", "SelfCost", "RedistributionLoss", "DeathAdjustment", "OtherAdjustment"};
	static final String[] CLOSE_REASONS = {"Quiescence", "DurationLimit", "Disabled", "UserReset", "ScopeChange", "SequenceGap", "Disconnected", "InvalidStream"};
	static final String[] ORIGINS = {"Direct", "Periodic", "Reflected", "Transferred", "LifeSteal", "Triggered", "Lethal", "Environmental"};
	
	/** Measurement-v2 origin rules shared by detail tuples and recap health entries. */
	static boolean validOrigin(int origin, int category, BigInteger source)
	{
		return switch (origin)
		{
			case 0 -> true;
			case 1, 5 -> category <= 1;
			case 2, 3, 6 -> category == 0;
			case 4 -> category == 1;
			default -> category == 0 && source.signum() == 0;
		}
		;
	}
	
	static final BigInteger CREDIT = BigInteger.valueOf(150);
	
	static final class Actor
	{
		final BigInteger id, _owner;
		final int _role;
		final BigInteger[] _totals;
		final BigInteger[] _retained = new BigInteger[10];
		BigInteger _healingCount = ZERO;
		int _deaths;
		boolean _graph;
		
		Actor(BigInteger id, BigInteger owner, int role, BigInteger[] totals)
		{
			this.id = id;
			_owner = owner;
			_role = role;
			_totals = totals;
			Arrays.fill(_retained, ZERO);
		}
		
		boolean friendly()
		{
			return _role < 2;
		}
		
		void add(int index, BigInteger amount)
		{
			_retained[index] = ReportInput.add(_retained[index], amount);
		}
	}
	
	final ReportInput _in;
	final Map<BigInteger, Actor> _actors = new HashMap<>();
	final Set<Long> _abilities = new HashSet<>();
	BigInteger _first, _last, _start, _end, _closed, _width, _omitted;
	int _coverage;
	boolean _graphOmitted;
	
	private ReportValidation(ReportInput in)
	{
		_in = in;
	}
	
	static Validated validate(byte[] bytes, byte[] server)
	{
		try (ReportInput in = new ReportInput(bytes))
		{
			in.object();
			require(in.integer("schema", 65535) == 1);
			byte[] expected = in.bytes("digest", 32);
			in.field("measurement");
			in.object();
			int begin = in.measurementStart();
			ReportValidation body = new ReportValidation(in);
			byte[] instance = body.measurement();
			in.end();
			in.end();
			in.eof();
			int finish = bytes.length - 1;
			require(Arrays.equals(instance, server));
			MessageDigest hash = MessageDigest.getInstance("SHA-256");
			hash.update(bytes, begin, finish - begin);
			byte[] actual = hash.digest();
			require(MessageDigest.isEqual(actual, expected));
			return new Validated(actual, instance);
		}
		catch (NoSuchAlgorithmException impossible)
		{
			throw new IllegalStateException(impossible);
		}
		catch (Invalid invalid)
		{
			throw invalid;
		}
		catch (RuntimeException invalid)
		{
			throw new Invalid();
		}
	}
	
	byte[] measurement()
	{
		require(_in.integer("measurement_version", 65535) == 2);
		byte[] server = _in.bytes("server", 16);
		require(!Arrays.equals(server, new byte[16]));
		require(_in.choice("chronicle", "Interlude") == 0);
		// Only a single recorded fight can be published; Overall snapshots remain local files.
		require(_in.choice("kind", "Fight", "Overall") == 0);
		require(_in.integer("segments", 0xffffffffL) == 1);
		BigInteger anchor = _in.decimal("epoch_started_at_ms");
		require(positive(_in.decimal("epoch")));
		_first = _in.decimal("first_sequence");
		_last = _in.decimal("last_sequence");
		require(positive(_first));
		lessEqual(_first, _last);
		_in.field("closed");
		_in.object();
		_in.field("span");
		_in.object();
		_start = _in.decimal("start_ms");
		_end = _in.decimal("end_ms");
		boolean partial = _in.bool("partial");
		_in.end();
		_closed = _in.decimal("closed_ms");
		int reason = _in.choice("reason", CLOSE_REASONS);
		_in.end();
		lessEqual(_start, _end);
		lessEqual(_end, _closed);
		lessEqual(_end.subtract(_start), BigInteger.valueOf(21_600_000));
		add(anchor, _closed);
		require(reason == 0 || partial);
		_coverage = (int) _in.integer("coverage", 32767);
		readActors();
		readAbilities();
		readDetails();
		_omitted = _in.decimal("omitted_detail_records");
		_width = _in.decimal("graph_width_ms");
		BigInteger[] q = _width.divideAndRemainder(BigInteger.valueOf(1000));
		require(q[1].signum() == 0 && q[0].signum() > 0 && q[0].bitCount() == 1);
		_graphOmitted = _in.bool("graph_omitted_series");
		require(!(positive(_omitted) || _graphOmitted) || (_coverage & 16384) != 0);
		compareTotals();
		ReportHistoryValidation.graphs(this);
		ReportHistoryValidation.deaths(this);
		return server;
	}
	
	void readActors()
	{
		_in.field("actors");
		_in.array();
		BigInteger previous = null;
		while (_in.item())
		{
			require(_actors.size() < 512);
			_in.current(START_OBJECT);
			_in.field("actor");
			_in.object();
			BigInteger id = _in.decimal("id");
			_in.integer("object_id", 0xffffffffL);
			BigInteger lifetime = _in.decimal("lifetime");
			BigInteger owner = _in.optional("owner");
			int role = _in.choice("role", ROLES);
			_in.nullableInteger("class_id", 65535);
			_in.bool("initially_dead");
			_in.name("name");
			_in.end();
			if (previous == null)
			{
				require(id.signum() == 0 && role == 3);
			}
			else
			{
				require(previous.compareTo(id) < 0);
			}
			require((role == 1) == (owner != null));
			require(id.signum() == 0 || (positive(lifetime) && role != 3));
			previous = id;
			_in.field("totals");
			_in.object();
			BigInteger[] t = new BigInteger[13];
			_in.field("damage");
			_in.object();
			t[0] = _in.decimal("amount");
			t[11] = _in.decimal("active_cs");
			_in.end();
			_in.field("healing");
			_in.object();
			t[1] = _in.decimal("amount");
			t[12] = _in.decimal("active_cs");
			_in.end();
			String[] names = {"damage_taken", "healing_taken", "overkill", "overheal", "unknown_damage_waste", "unknown_heal_waste", "outcomes", "applications", "deaths"};
			for (int i = 0; i < names.length; i++)
			{
				t[i + 2] = _in.decimal(names[i]);
			}
			_in.end();
			_in.end();
			lessEqual(t[11], t[8].multiply(CREDIT));
			_actors.put(id, new Actor(id, owner, role, t));
		}
		require(!_actors.isEmpty());
		for (Actor actor : _actors.values())
		{
			if (actor._owner != null)
			{
				require(actor(actor._owner)._role == 0);
			}
		}
	}
	
	void readAbilities()
	{
		_in.field("abilities");
		_in.array();
		long previous = -1;
		while (_in.item())
		{
			require(_abilities.size() < 1024);
			_in.current(START_OBJECT);
			long id = _in.integer("id", 0xffffffffL);
			require(id > previous && (previous >= 0 || id == 0));
			previous = id;
			_abilities.add(id);
			_in.integer("skill_id", 0xffffffffL);
			_in.integer("level", 65535);
			_in.name("name");
			_in.end();
		}
		require(!_abilities.isEmpty());
	}
	
	record DetailKey(BigInteger source, BigInteger target, long ability, int kind, int category, int known, int flags, int origin) implements Comparable<DetailKey>
	{
		@Override
		public int compareTo(DetailKey b)
		{
			int c = source.compareTo(b.source);
			if (c != 0)
			{
				return c;
			}
			c = target.compareTo(b.target);
			if (c != 0)
			{
				return c;
			}
			c = Long.compare(ability, b.ability);
			if (c != 0)
			{
				return c;
			}
			c = Integer.compare(kind, b.kind);
			if (c != 0)
			{
				return c;
			}
			c = Integer.compare(category, b.category);
			if (c != 0)
			{
				return c;
			}
			c = Integer.compare(known, b.known);
			if (c != 0)
			{
				return c;
			}
			c = Integer.compare(flags, b.flags);
			return c != 0 ? c : Integer.compare(origin, b.origin);
		}
	}
	
	int[] outcome()
	{
		_in.field("outcome");
		_in.object();
		int known = (int) _in.integer("known", 63), flags = (int) _in.integer("flags", 63);
		_in.end();
		require((flags & ~known) == 0 && ((flags & 1) == 0 || (flags & (4 | 32)) == 0) && ((flags & 2) == 0 || (flags & 4) == 0));
		return new int[] {known, flags};
	}
	
	record Distribution(BigInteger count, BigInteger amount, BigInteger requested, BigInteger requestedUnknown, BigInteger waste, BigInteger wasteUnknown, BigInteger minimum, BigInteger maximum)
	{
		void empty()
		{
			require(count.signum() == 0 && amount.signum() == 0 && requested.signum() == 0 && requestedUnknown.signum() == 0 && waste.signum() == 0 && wasteUnknown.signum() == 0 && minimum == null && maximum == null);
		}
		
		/** Outcome tuples: known resolved amounts of landed results only, never request/waste. */
		void resolved(BigInteger outcomes, int flags)
		{
			if (count.signum() == 0)
			{
				empty();
				return;
			}
			require((flags & 1) != 0 && minimum != null && maximum != null && requested.signum() == 0 && requestedUnknown.signum() == 0 && waste.signum() == 0 && wasteUnknown.signum() == 0);
			lessEqual(count, outcomes);
			lessEqual(minimum, maximum);
			lessEqual(minimum.multiply(count), amount);
			lessEqual(amount, maximum.multiply(count));
		}
		
		void validate()
		{
			require(positive(count) && minimum != null && maximum != null);
			lessEqual(minimum, maximum);
			lessEqual(requestedUnknown, count);
			lessEqual(wasteUnknown, count);
			lessEqual(minimum.multiply(count), amount);
			lessEqual(amount, maximum.multiply(count));
			if (requestedUnknown.signum() == 0 && wasteUnknown.signum() == 0)
			{
				require(add(amount, waste).equals(requested));
			}
		}
	}
	
	Distribution distribution()
	{
		_in.field("distribution");
		_in.object();
		Distribution d = new Distribution(_in.decimal("count"), _in.decimal("amount"), _in.decimal("requested"), _in.decimal("requested_unknown"), _in.decimal("waste"), _in.decimal("waste_unknown"), _in.optional("minimum"), _in.optional("maximum"));
		_in.end();
		return d;
	}
	
	void readDetails()
	{
		_in.field("details");
		_in.array();
		DetailKey previous = null;
		int count = 0;
		while (_in.item())
		{
			require(++count <= 8192);
			_in.current(START_OBJECT);
			_in.field("key");
			_in.object();
			BigInteger source = _in.decimal("source"), target = _in.decimal("target");
			long ability = _in.integer("ability", 0xffffffffL);
			Actor src = actor(source), dst = actor(target);
			require(_abilities.contains(ability));
			_in.field("kind");
			int kind, category = 0;
			if (_in._parser.nextToken() == START_OBJECT)
			{
				kind = 1;
				category = _in.choice("Health", CATEGORIES);
				_in.end();
			}
			else
			{
				_in.current(VALUE_STRING);
				kind = 2 * choiceValue(_in._parser.getString(), "Outcome", "Application");
			}
			int[] flags = outcome();
			int origin = _in.choice("origin", ORIGINS);
			_in.end();
			DetailKey key = new DetailKey(source, target, ability, kind, category, flags[0], flags[1], origin);
			require(previous == null || previous.compareTo(key) < 0);
			previous = key;
			_in.field("value");
			_in.object();
			Distribution d = distribution();
			BigInteger outcomes = _in.decimal("outcomes"), applications = _in.decimal("applications");
			_in.end();
			_in.end();
			if (kind == 0)
			{
				damageDirection(src, dst);
				require(positive(outcomes) && applications.signum() == 0);
				require(origin != 3 && origin != 4 && origin != 7);
				d.resolved(outcomes, flags[1]);
				src.add(8, outcomes);
			}
			else if (kind == 2)
			{
				require(target.signum() == 0 && positive(applications) && outcomes.signum() == 0 && origin == 0);
				d.empty();
				src.add(9, applications);
			}
			else
			{
				require(positive(target) && outcomes.signum() == 0 && applications.signum() == 0 && validOrigin(origin, category, source));
				d.validate();
				if (category == 0)
				{
					damageDirection(src, dst);
					src.add(0, d.amount);
					src.add(4, d.waste);
					src.add(6, d.wasteUnknown);
					dst.add(2, d.amount);
				}
				else if (category == 1)
				{
					require(src._role != 2 && dst.friendly());
					src.add(1, d.amount);
					src.add(5, d.waste);
					src.add(7, d.wasteUnknown);
					src._healingCount = add(src._healingCount, d.count);
					dst.add(3, d.amount);
				}
			}
		}
	}
	
	void compareTotals()
	{
		for (Actor actor : _actors.values())
		{
			for (int i = 0; i < 10; i++)
			{
				lessEqual(actor._retained[i], actor._totals[i]);
				if (_omitted.signum() == 0)
				{
					require(actor._retained[i].equals(actor._totals[i]));
				}
			}
			if (_omitted.signum() == 0)
			{
				lessEqual(actor._totals[12], actor._healingCount.multiply(CREDIT));
			}
		}
	}
	
	Actor actor(BigInteger id)
	{
		Actor actor = _actors.get(id);
		require(actor != null);
		return actor;
	}
	
	static void damageDirection(Actor source, Actor target)
	{
		require(((source.friendly() || source._role == 3) && target._role == 2) || ((source._role >= 2) && target.friendly()));
	}
}
