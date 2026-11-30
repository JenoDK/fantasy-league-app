package com.jeno.fantasyleague.backend.data.service.repo.weeklywinner;

import com.jeno.fantasyleague.backend.model.League;
import com.jeno.fantasyleague.backend.model.LeagueUser;
import com.jeno.fantasyleague.backend.model.User;
import com.jeno.fantasyleague.backend.model.WeeklyWinner;

import java.util.Optional;

public interface WeeklyWinnerService {

	/**
	 * Snapshot the current leader(s) of every active World Cup 2026 league and store them as this
	 * week's winner. Triggered on a schedule, but exposed so it can be invoked manually.
	 */
	void recordWeeklyWinners();

	/**
	 * Send this week's email for the given league to only the given user, as it would look if it were
	 * sent now. Saves nothing, so other members see no popup and the streak is unchanged.
	 *
	 * @return false if nobody in the league has scored yet, so there is nothing to send
	 */
	boolean sendTestEmail(League league, User recipient);

	/**
	 * The most recent weekly-winner announcement for the league that the given member has not seen yet,
	 * or empty if there is none / it was already seen.
	 */
	Optional<WeeklyWinner> getLatestUnseen(League league, LeagueUser leagueUser);

}
