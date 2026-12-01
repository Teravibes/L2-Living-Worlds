package org.l2jmobius.gameserver.model.olympiad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Read-only snapshot for protocol clients; matchmaking and stadium ownership stay native. */
public final class ClassicOlympiadView
{
    public record Match(int arena, int type, int state, String first, String second) { }
    private ClassicOlympiadView() { }

    public static List<Match> matches()
    {
        final List<Match> rows=new ArrayList<>();
        for (OlympiadGame game:new ArrayList<>(OlympiadManager.getInstance().getOlympiadGames().values()))
        {
            if (game==null || game._aborted || !game._gamestarted) continue;
            final var first=game._playerOne; final var second=game._playerTwo;
            if (first==null || second==null || !first.isInOlympiadMode() || !second.isInOlympiadMode()) continue;
            if (first.getOlympiadGameId()!=game._stadiumID || second.getOlympiadGameId()!=game._stadiumID) continue;
            rows.add(new Match(game._stadiumID,game._type==CompetitionType.CLASSED?2:1,
                first.isOlympiadStart()&&second.isOlympiadStart()?2:1,first.getName(),second.getName()));
        }
        rows.sort(Comparator.comparingInt(Match::arena));
        return List.copyOf(rows);
    }
}
