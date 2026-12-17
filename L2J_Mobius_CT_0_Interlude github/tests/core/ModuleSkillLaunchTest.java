import java.util.Collections;

import org.l2jmobius.gameserver.modules.ModuleDamage;
import org.l2jmobius.gameserver.modules.ModuleHandles;

/** ModuleDamage.launched reaches a registered listener and a throwing listener does not stop the next. No server. */
public class ModuleSkillLaunchTest
{
	public static void main(String[] args) throws Exception
	{
		final int[] calls = new int[1];
		final java.lang.reflect.Constructor<ModuleDamage> make = ModuleDamage.class.getDeclaredConstructor(ModuleHandles.class);
		make.setAccessible(true);
		final ModuleDamage damage = make.newInstance(new ModuleHandles("launch-test"));
		damage.addLaunchListener((caster, skill, targets) ->
		{
			throw new IllegalStateException("boom");
		});
		damage.addLaunchListener((caster, skill, targets) -> calls[0] += targets.size() + 1);
		ModuleDamage.launched(null, null, Collections.emptyList());
		if (calls[0] != 1)
		{
			System.out.println("FAIL: listener calls " + calls[0]);
			System.exit(1);
		}
		System.out.println("ModuleSkillLaunchTest ok");
	}
}
