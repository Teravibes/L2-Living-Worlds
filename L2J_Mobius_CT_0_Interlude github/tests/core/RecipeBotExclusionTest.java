import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;

import org.l2jmobius.gameserver.data.xml.RecipeData;

/**
 * Players-only recipes: a recipe a module adds bumps RecipeData's version (bot caches rebuild), and a bot exclusion is
 * kept and moves the version only when it changes. Run from the game folder:
 * <pre>
 * CP="$(ls dist/libs/*.jar | grep -v sources | tr '\n' ':')"; OUT="$(mktemp -d)"
 * javac -nowarn -proc:none -cp "$CP" -sourcepath java -d "$OUT" tests/core/RecipeBotExclusionTest.java && java -cp "$OUT:$CP" RecipeBotExclusionTest
 * </pre>
 */
public class RecipeBotExclusionTest
{
	/** RecipeData without the datapack file. */
	static class Empty extends RecipeData
	{
		@Override
		public void load()
		{
		}
	}

	public static void main(String[] args) throws Exception
	{
		final RecipeData data = new Empty();
		final String xml = "<list><item id=\"9001\" recipeId=\"57\" name=\"mk_test\" craftLevel=\"1\" type=\"dwarven\" successRate=\"100\"><ingredient id=\"1864\" count=\"1\"/><production id=\"1\" count=\"1\"/><statUse name=\"MP\" value=\"30\"/></item></list>";
		final Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

		int version = data.getVersion();
		data.parseDocument(document, new File("recipes.xml"));
		check(data.getRecipeList(9001) != null, "module recipe added");
		check(data.getVersion() != version, "adding recipes moves the version");

		check(!data.isBotExcluded(9001), "bots see recipes by default");
		version = data.getVersion();
		data.setBotExcluded(9001, true);
		check(data.isBotExcluded(9001) && (data.getVersion() != version), "exclusion kept and moves the version");
		version = data.getVersion();
		data.setBotExcluded(9001, true);
		check(data.getVersion() == version, "same exclusion again does not move the version");
		data.setBotExcluded(9001, false);
		check(!data.isBotExcluded(9001) && (data.getVersion() != version), "allowing again moves the version");
		System.out.println("RecipeBotExclusionTest: OK");
	}

	private static void check(boolean ok, String what)
	{
		if (!ok)
		{
			throw new AssertionError(what);
		}
	}
}
