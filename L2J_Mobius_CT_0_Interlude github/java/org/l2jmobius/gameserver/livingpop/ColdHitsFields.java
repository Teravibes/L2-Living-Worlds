/*
 * Copyright (c) 2013 L2jMobius
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.livingpop;

import java.lang.reflect.Field;

/**
 * Cold sim 4.0: reads an effect handler's parameter fields. The handlers are scripts compiled at startup, so their
 * parameters (a Summon effect's servitor, a potion's heal) are read by field name rather than through a typed API.
 */
final class ColdHitsFields
{
	private ColdHitsFields()
	{
	}

	static int intField(Object effect, String name, int fallback)
	{
		final Object value = objectField(effect, name);
		return (value instanceof Number number) ? number.intValue() : fallback;
	}

	static double floatField(Object effect, String name, double fallback)
	{
		final Object value = objectField(effect, name);
		return (value instanceof Number number) ? number.doubleValue() : fallback;
	}

	@SuppressWarnings("unchecked")
	static <T> T objectField(Object effect, String name)
	{
		try
		{
			final Field field = effect.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return (T) field.get(effect);
		}
		catch (ReflectiveOperationException | RuntimeException e)
		{
			return null;
		}
	}
}
