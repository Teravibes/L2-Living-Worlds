package org.l2jmobius.gameserver.fermata.combatmeter;

import static org.l2jmobius.gameserver.fermata.combatmeter.ReportInput.*;
import static org.l2jmobius.gameserver.fermata.combatmeter.ReportInput.JsonToken.*;
import java.math.BigInteger;

/** Streaming graph/recap validation over the same actor indexes as summary conservation. */
final class ReportHistoryValidation
{
	private ReportHistoryValidation()
	{
	}
	
	static void graphs(ReportValidation b)
	{
		ReportInput in = b._in;
		in.field("graphs");
		in.array();
		BigInteger previous = null;
		BigInteger maxBuckets = b._end.subtract(b._start).divide(b._width).add(BigInteger.ONE);
		int count = 0;
		while (in.item())
		{
			require(++count <= 64);
			in.current(START_OBJECT);
			BigInteger id = in.decimal("actor");
			require(previous == null || previous.compareTo(id) < 0);
			previous = id;
			ReportValidation.Actor actor = b.actor(id);
			require(actor.friendly());
			actor._graph = true;
			in.field("buckets");
			in.array();
			BigInteger damage = ZERO, healing = ZERO;
			int buckets = 0;
			while (in.item())
			{
				require(++buckets <= 720);
				lessEqual(BigInteger.valueOf(buckets), maxBuckets);
				in.current(START_ARRAY);
				damage = add(damage, in.decimal());
				healing = add(healing, in.decimal());
				in.expect(END_ARRAY);
			}
			require(buckets > 0 && damage.equals(actor._totals[0]) && healing.equals(actor._totals[1]));
			in.end();
		}
		if (!b._graphOmitted)
		{
			for (ReportValidation.Actor actor : b._actors.values())
			{
				if (actor.friendly() && (positive(actor._totals[0]) || positive(actor._totals[1])))
				{
					require(actor._graph);
				}
			}
		}
	}
	
	static void deaths(ReportValidation b)
	{
		ReportInput in = b._in;
		in.field("deaths");
		in.array();
		BigInteger previousSequence = ZERO, previousTime = ZERO;
		int count = 0;
		while (in.item())
		{
			require(++count <= 128);
			in.current(START_OBJECT);
			BigInteger sequence = in.decimal("sequence"), time = in.decimal("timestamp_ms");
			require(previousSequence.compareTo(sequence) < 0);
			lessEqual(previousTime, time);
			previousSequence = sequence;
			previousTime = time;
			lessEqual(b._first, sequence);
			lessEqual(sequence, b._last);
			lessEqual(b._start, time);
			lessEqual(time, b._closed);
			BigInteger id = in.decimal("actor");
			ReportValidation.Actor actor = b.actor(id);
			require(actor.friendly());
			actor._deaths++;
			b.actor(in.decimal("killer"));
			cause(in.optional("cause"), sequence);
			in.field("recap");
			in.array();
			BigInteger priorSequence = ZERO, priorTime = ZERO;
			int entries = 0;
			while (in.item())
			{
				require(++entries <= 64);
				in.current(START_OBJECT);
				BigInteger entrySequence = in.decimal("sequence"), entryTime = in.decimal("timestamp_ms");
				require(priorSequence.compareTo(entrySequence) < 0);
				lessEqual(priorTime, entryTime);
				priorSequence = entrySequence;
				priorTime = entryTime;
				lessEqual(b._first, entrySequence);
				require(entrySequence.compareTo(sequence) < 0);
				lessEqual(b._start, entryTime);
				lessEqual(entryTime, time);
				health(b, id, entrySequence);
				in.end();
			}
			in.bool("earlier_omitted");
			in.end();
		}
		for (ReportValidation.Actor actor : b._actors.values())
		{
			BigInteger actual = BigInteger.valueOf(actor._deaths);
			lessEqual(actual, actor._totals[10]);
			if (actor.friendly() && (b._coverage & 16384) == 0)
			{
				require(actual.equals(actor._totals[10]));
			}
		}
	}
	
	static void cause(BigInteger cause, BigInteger sequence)
	{
		if (cause != null)
		{
			require(positive(cause) && cause.compareTo(sequence) < 0);
		}
	}
	
	private static void health(ReportValidation b, BigInteger target, BigInteger sequence)
	{
		ReportInput in = b._in;
		in.field("health");
		in.object();
		BigInteger source = in.decimal("source");
		b.actor(source);
		require(in.decimal("target").equals(target));
		require(b._abilities.contains(in.integer("ability", 0xffffffffL)));
		int category = in.choice("category", ReportValidation.CATEGORIES);
		BigInteger applied = in.decimal("applied");
		BigInteger requested = in.optional("requested"), waste = in.optional("waste");
		boolean positive = in.bool("positive_effective"), gain = in.bool("gain"), concurrent = in.bool("concurrent_adjustment");
		in.decimal("hp_after");
		cause(in.optional("cause"), sequence);
		b.outcome();
		require(ReportValidation.validOrigin(in.choice("origin", ReportValidation.ORIGINS), category, source));
		in.end();
		require(category != 0 || !(gain || positive));
		require(category != 1 || (gain && (!positive(applied) || positive)));
		require(category == 1 || !positive);
		require(!concurrent || waste == null);
		if (waste != null)
		{
			require(category <= 1 && add(applied, waste).equals(requested));
		}
	}
}
