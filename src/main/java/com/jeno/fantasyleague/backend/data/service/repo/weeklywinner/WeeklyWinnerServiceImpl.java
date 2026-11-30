package com.jeno.fantasyleague.backend.data.service.repo.weeklywinner;

import com.jeno.fantasyleague.backend.data.repository.LeagueRepository;
import com.jeno.fantasyleague.backend.data.repository.LeagueUserRepository;
import com.jeno.fantasyleague.backend.data.repository.WeeklyWinnerRepository;
import com.jeno.fantasyleague.backend.data.service.email.ApplicationEmailService;
import com.jeno.fantasyleague.backend.data.service.repo.league.LeagueService;
import com.jeno.fantasyleague.backend.data.service.repo.league.UserLeagueScore;
import com.jeno.fantasyleague.backend.model.League;
import com.jeno.fantasyleague.backend.model.LeagueUser;
import com.jeno.fantasyleague.backend.model.User;
import com.jeno.fantasyleague.backend.model.WeeklyWinner;
import com.jeno.fantasyleague.backend.model.enums.Template;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Component
@Transactional
public class WeeklyWinnerServiceImpl implements WeeklyWinnerService {

	private static final Logger LOG = LogManager.getLogger(WeeklyWinnerServiceImpl.class.getName());

	// Scores are doubles; treat anything within this margin of the max as tied for first place.
	private static final double TIE_EPSILON = 1e-9;

	private static final String STANDINGS_URL = "https://jenodk.com/fantasy-league";

	// Placeholders: %1$s = winner name(s), %2$d = weeks in a row on top, %3$s = league name.
	// Rotated by ISO week number, independently of the jokes, so the combinations keep changing.
	private static final List<String> SUBJECTS = List.of(
			"Week %2$d of %1$s's reign: still undefeated",
			"Breaking news: %1$s is still number one in %3$s",
			"Your weekly reminder that %1$s won",
			"%3$s update: nothing has changed (again)",
			"%1$s: %2$d weeks at the top and counting",
			"Still the champion: %1$s",
			"Weekly report from %3$s: same winner, new joke",
			"Has anyone beaten %1$s yet? (No.)",
			"%2$d weeks later, %1$s is still celebrating",
			"Official: %1$s is still the boss of %3$s");

	// Kept short and literal so they work for people who don't speak English as a first language.
	private static final List<String> JOKES = List.of(
			"Why was Cinderella so bad at football? Her coach was a pumpkin.",
			"Why are fish bad at football? They are afraid of the net.",
			"What do footballers and magicians have in common? They both do hat tricks.",
			"Why did the football go to the doctor? It felt a bit flat.",
			"What lights up a football stadium? A football match.",
			"Why don't skeletons play football? They have no body to play with.",
			"What did the ball say to the footballer? \"I get a kick out of you.\"");

	// Used once every joke above has been sent once. The last ones need more English wordplay.
	private static final List<String> BACKUP_JOKES = List.of(
			"Where do footballers go dancing? To the foot-ball.",
			"Why was the football pitch so wet? The players kept dribbling.",
			"What is a ghost's favourite position? Ghoulkeeper.",
			"Why did the footballer bring string to the match? To tie up the game.",
			"Why do grasshoppers love football? They watch cricket the rest of the year. Never mind.",
			"Why did the goalkeeper join the bakery? He was great with rolls.",
			"Why did the striker bring a suitcase? He was told he was going on a long run.",
			"Why is a football stadium always cold? Too many fans.",
			"Why can't you play football in the jungle? Too many cheetahs.",
			"Why did the chicken get a red card? Fowl play.",
			"What do you call a pig that plays football? A ball hog.");

	private static final List<String> ALL_JOKES = Stream.concat(JOKES.stream(), BACKUP_JOKES.stream())
			.collect(Collectors.toUnmodifiableList());

	// First Sunday the jokes above are sent. Each week after it moves one joke further down ALL_JOKES.
	private static final LocalDate JOKES_START = LocalDate.of(2026, 12, 6);

	@Autowired
	private LeagueService leagueService;
	@Autowired
	private LeagueRepository leagueRepository;
	@Autowired
	private LeagueUserRepository leagueUserRepository;
	@Autowired
	private WeeklyWinnerRepository weeklyWinnerRepository;
	@Autowired
	private ApplicationEmailService emailService;

	// Every Sunday at 20:00 Belgian local time (handles CET/CEST DST automatically).
	@Scheduled(cron = "0 0 20 * * SUN", zone = "Europe/Brussels")
	@Override
	public void recordWeeklyWinners() {
		List<League> leagues = leagueRepository.findByTemplate(Template.FIFA_WORLD_CUP_2026).stream()
				.filter(League::getActive)
				.collect(Collectors.toList());
		LOG.info("Recording weekly winners for {} active World Cup 2026 league(s)", leagues.size());
		leagues.forEach(this::recordForLeague);
	}

	@Override
	public boolean sendTestEmail(League league, User recipient) {
		List<UserLeagueScore> scores = leagueService.getTotalLeagueScores(league);
		double topScore = topScore(scores);
		if (topScore <= 0.0) {
			return false;
		}
		Set<User> winners = winners(scores, topScore);
		// Nothing is saved, so count this send as the next week on top, like the real Sunday run would.
		int weeksOnTop = consecutiveRecordsWithWinners(league, winners) + 1;
		WeeklyEmail email = buildEmail(league, winners, topScore, weeksOnTop);
		emailService.sendHtmlEmail("[TEST] " + email.subject(), email.plainTextBody(), email.htmlBody(), recipient);
		LOG.info("Sent test weekly winner email for league '{}' to {}", league.getName(), recipient.getUsername());
		return true;
	}

	private void recordForLeague(League league) {
		List<UserLeagueScore> scores = leagueService.getTotalLeagueScores(league);
		double topScore = topScore(scores);
		if (topScore <= 0.0) {
			// Nobody has scored yet (e.g. before the tournament) - nothing meaningful to announce.
			return;
		}
		Set<User> winners = winners(scores, topScore);

		WeeklyWinner weeklyWinner = new WeeklyWinner();
		weeklyWinner.setLeague(league);
		weeklyWinner.setWinners(winners);
		weeklyWinner.setTopScore(topScore);
		weeklyWinner.setAnnouncedAt(LocalDateTime.now());
		weeklyWinnerRepository.saveAndFlush(weeklyWinner);
		LOG.info("Weekly winner for league '{}': {} with {} points", league.getName(),
				winners.stream().map(User::getUsername).collect(Collectors.joining(", ")), topScore);

		// The record just saved is included in the count, so this is always at least 1.
		emailAllMembers(league, buildEmail(league, winners, topScore, consecutiveRecordsWithWinners(league, winners)));
	}

	private double topScore(List<UserLeagueScore> scores) {
		return scores.stream().mapToDouble(this::totalScore).max().orElse(0.0);
	}

	private Set<User> winners(List<UserLeagueScore> scores, double topScore) {
		return scores.stream()
				.filter(score -> totalScore(score) >= topScore - TIE_EPSILON)
				.map(UserLeagueScore::getUser)
				.collect(Collectors.toSet());
	}

	/**
	 * Number of consecutive weekly records, newest first, with exactly the same winners.
	 */
	private int consecutiveRecordsWithWinners(League league, Set<User> winners) {
		Set<Long> winnerIds = userIds(winners);
		int weeks = 0;
		for (WeeklyWinner record : weeklyWinnerRepository.findByLeagueOrderByIdDesc(league)) {
			if (!userIds(record.getWinners()).equals(winnerIds)) {
				break;
			}
			weeks++;
		}
		return weeks;
	}

	private Set<Long> userIds(Set<User> users) {
		return users.stream().map(User::getId).collect(Collectors.toSet());
	}

	private record WeeklyEmail(String subject, String plainTextBody, String htmlBody) {
	}

	private WeeklyEmail buildEmail(League league, Set<User> winners, double topScore, int weeksOnTop) {
		String names = winners.stream().map(User::getUsername).sorted().collect(Collectors.joining(" & "));
		String scoreText = topScore == Math.floor(topScore) ? String.valueOf((long) topScore) : String.valueOf(topScore);
		LocalDate today = LocalDate.now(ZoneId.of("Europe/Brussels"));
		int week = today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);

		String subject = String.format(SUBJECTS.get(week % SUBJECTS.size()), names, weeksOnTop, league.getName());
		long jokeIndex = Math.max(0, ChronoUnit.WEEKS.between(JOKES_START, today));
		String joke = ALL_JOKES.get((int) (jokeIndex % ALL_JOKES.size()));

		String leaderLine = winners.size() == 1
				? names + " leads " + league.getName() + " with " + scoreText + " points."
				: names + " share first place in " + league.getName() + " with " + scoreText + " points.";
		String streakLine = weeksOnTop == 1
				? "This is their first week at the top."
				: "That is " + weeksOnTop + " weeks in a row at the top.";
		String plainTextBody = leaderLine + "\n" + streakLine + "\n\n"
				+ "Joke of the week:\n" + joke + "\n\n"
				+ "See the full standings: " + STANDINGS_URL + "\n\n"
				+ "--\n"
				+ "Want to stop these emails? Unsubscribe: COMING SOON";
		String htmlBody = renderHtml(league.getName(), names, winners.size() > 1, scoreText, weeksOnTop, joke);
		return new WeeklyEmail(subject, plainTextBody, htmlBody);
	}

	private void emailAllMembers(League league, WeeklyEmail email) {
		leagueUserRepository.findByLeague(league).stream()
				.map(LeagueUser::getUser)
				.forEach(user -> {
					try {
						emailService.sendHtmlEmail(email.subject(), email.plainTextBody(), email.htmlBody(), user);
					} catch (Exception e) {
						LOG.warn("Failed to send weekly winner email to {}", user.getEmail(), e);
					}
				});
	}

	/**
	 * Email HTML uses tables and inline styles on purpose: Outlook and Gmail ignore most modern CSS.
	 */
	private String renderHtml(String leagueName, String names, boolean tied, String scoreText, int weeksOnTop, String joke) {
		String template = """
				<!doctype html>
				<html>
				<body style="margin:0;padding:0;background:#eef2f7;">
				<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#eef2f7;">
				<tr><td align="center" style="padding:24px 12px;">
				  <table role="presentation" width="100%" cellpadding="0" cellspacing="0"
				         style="max-width:520px;background:#ffffff;border:1px solid #cbd5e1;border-radius:16px;overflow:hidden;font-family:Arial,Helvetica,sans-serif;color:#1f2937;">
				    <tr><td align="center" style="background:#1e40af;padding:28px 24px 24px;">
				      <div style="font-size:44px;line-height:1;">&#127942;</div>
				      <div style="margin-top:10px;font-size:12px;letter-spacing:2px;text-transform:uppercase;color:#bfdbfe;">{{league}} &middot; weekly report</div>
				      <div style="margin-top:12px;font-size:28px;font-weight:bold;color:#ffffff;">{{names}}</div>
				      <div style="margin-top:6px;font-size:15px;color:#fdba74;">{{title}}</div>
				    </td></tr>
				    <tr><td style="padding:24px 24px 8px;">
				      <table role="presentation" width="100%" cellpadding="0" cellspacing="0"><tr>
				        <td width="50%" align="center" style="padding:14px 6px;background:#eff6ff;border-radius:12px;">
				          <div style="font-size:30px;font-weight:bold;color:#1d4ed8;">{{score}}</div>
				          <div style="font-size:12px;color:#4b5563;text-transform:uppercase;letter-spacing:1px;">points</div>
				        </td>
				        <td width="12">&nbsp;</td>
				        <td width="50%" align="center" style="padding:14px 6px;background:#fff7ed;border-radius:12px;">
				          <div style="font-size:30px;font-weight:bold;color:#c2410c;">{{weeks}}</div>
				          <div style="font-size:12px;color:#4b5563;text-transform:uppercase;letter-spacing:1px;">{{weeksLabel}}</div>
				        </td>
				      </tr></table>
				    </td></tr>
				    <tr><td style="padding:16px 24px 8px;">
				      <div style="background:#f9fafb;border-left:4px solid #f97316;border-radius:8px;padding:16px 18px;">
				        <div style="font-size:12px;font-weight:bold;color:#c2410c;text-transform:uppercase;letter-spacing:1px;">&#128514; Joke of the week</div>
				        <div style="margin-top:8px;font-size:16px;line-height:1.5;color:#1f2937;">{{joke}}</div>
				      </div>
				    </td></tr>
				    <tr><td align="center" style="padding:20px 24px 28px;">
				      <a href="{{url}}" style="display:inline-block;background:#1d4ed8;color:#ffffff;text-decoration:none;font-weight:bold;font-size:15px;padding:12px 28px;border-radius:999px;">See the standings</a>
				    </td></tr>
				  </table>
				  <div style="margin-top:14px;font-family:Arial,Helvetica,sans-serif;font-size:12px;line-height:1.6;color:#6b7280;">
				    You get this email because you are a member of {{league}}.<br>
				    Want to stop these emails?
				    <span style="color:#9ca3af;text-decoration:underline line-through;">Unsubscribe</span>
				    <span style="display:inline-block;margin-left:4px;padding:1px 7px;background:#e5e7eb;color:#4b5563;border-radius:999px;font-size:10px;font-weight:bold;letter-spacing:1px;">COMING SOON</span>
				  </div>
				</td></tr>
				</table>
				</body>
				</html>
				""";
		String title = tied ? "share first place" : "is still number one";
		return template
				.replace("{{league}}", HtmlUtils.htmlEscape(leagueName))
				.replace("{{names}}", HtmlUtils.htmlEscape(names))
				.replace("{{title}}", title)
				.replace("{{score}}", scoreText)
				.replace("{{weeks}}", String.valueOf(weeksOnTop))
				.replace("{{weeksLabel}}", weeksOnTop == 1 ? "week on top" : "weeks on top")
				.replace("{{joke}}", HtmlUtils.htmlEscape(joke))
				.replace("{{url}}", STANDINGS_URL);
	}

	private double totalScore(UserLeagueScore score) {
		return score.getScoresPerGame().values().stream().mapToDouble(Double::doubleValue).sum();
	}

	@Override
	public Optional<WeeklyWinner> getLatestUnseen(League league, LeagueUser leagueUser) {
		Optional<WeeklyWinner> latest = weeklyWinnerRepository.findTopByLeagueOrderByIdDesc(league);
		if (latest.isEmpty()) {
			return Optional.empty();
		}
		Long lastSeenId = leagueUser.getLast_seen_weekly_winner_id();
		if (lastSeenId != null && lastSeenId.equals(latest.get().getId())) {
			return Optional.empty();
		}
		return latest;
	}

}
