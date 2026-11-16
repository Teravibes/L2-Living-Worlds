CUSTOM SHOP LISTS (BUYLISTS)

This folder is for your own shop lists: what an NPC merchant sells and at what price. The server reads it only when
CustomBuyListLoad = True in game/config/General.ini (it is False by default). Restart the server after a change.

How to add one
1. Copy TEMPLATE.xml.txt and rename the copy to the list id followed by .xml, for example 9000100.xml.
   The file name is the list id. Use an id no stock list uses (the stock lists are in data/buylists). A file here with
   the same id as a stock list replaces that stock list completely.
2. In <npcs>, put the id of every NPC that may open the list. A list with no NPC listed can not be opened.
3. Add one <item> line for each item the shop sells.
4. Make the NPC open the list: its html needs a link like
   <a action="bypass -h npc_%objectId%_Buy 9000100">Buy</a>
   The stock merchants already link to their own list ids, so replacing a stock list (same id) needs no html change.

The <item> line
   id             the item id (required)
   price          the price in adena. Leave it out to use the item's normal price.
                  With CorrectPrices = True (General.ini) a price below what the item sells back for is raised to that.
   count          how many the shop has. Leave it out for an endless supply.
   restock_delay  minutes until a sold-out item is back to its full count (only with count).

Files that do not end in .xml (like this one and the template) are ignored.
