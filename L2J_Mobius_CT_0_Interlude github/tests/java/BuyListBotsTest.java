import java.io.StringReader;
import java.nio.file.Path;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import org.l2jmobius.gameserver.model.buylist.BuyListBots;

/** The bots attribute of a buylist xml: absent means allowed, only an explicit false turns it off, and the xsd accepts both forms. */
public class BuyListBotsTest
{
	private static int failures = 0;

	private static void check(boolean ok, String what)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}

	private static boolean valid(Schema schema, String xml)
	{
		try
		{
			schema.newValidator().validate(new StreamSource(new StringReader(xml)));
			return true;
		}
		catch (Exception e)
		{
			return false;
		}
	}

	public static void main(String[] args) throws Exception
	{
		check(BuyListBots.fromAttribute(null), "no attribute allows bots");
		check(BuyListBots.fromAttribute("true"), "true allows bots");
		check(BuyListBots.fromAttribute("1"), "1 allows bots");
		check(!BuyListBots.fromAttribute("false"), "false turns bots off");
		check(!BuyListBots.fromAttribute(" false "), "false with spaces turns bots off");
		check(!BuyListBots.fromAttribute("0"), "0 turns bots off");

		final Schema schema = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(Path.of("dist/game/data/xsd/buylist.xsd").toFile());
		final String body = "<npcs><npc>30001</npc></npcs><item id=\"57\" price=\"1\" /></list>";
		check(valid(schema, "<list>" + body), "xsd accepts a list without bots");
		check(valid(schema, "<list bots=\"true\">" + body), "xsd accepts bots=true");
		check(valid(schema, "<list bots=\"false\">" + body), "xsd accepts bots=false");
		check(!valid(schema, "<list bots=\"maybe\">" + body), "xsd rejects a bots value that is not a boolean");

		if (failures > 0)
		{
			System.out.println(failures + " failure(s)");
			System.exit(1);
		}
		System.out.println("BuyListBotsTest: all checks passed");
	}
}
