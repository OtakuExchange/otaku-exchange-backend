# Ranked Seasons

Status: **proposal** (not implemented)

## Goals

- Make money mean something: a player's balance in a topic decides a visible rank.
- Keep people active. Activity alone should get a player to about Platinum; skill
  decides Diamond and above.
- Replace the daily money stream and the $500 first-bet match, which inflate
  balances so much that fixed rank thresholds stop meaning anything.
- Work for 50–100 ranked players per topic, and keep working at ~1,000.

## Summary

| Area | Rule |
|---|---|
| Season | Per topic, one split of that game's major league (LCS, RLCS, ALGS, ...). |
| Topic money | Each topic has its own balance per player, starting at $500 each season. It can only be used on that topic's events. |
| General money | Lifetime total of what a player has gained or lost across all topics. Used for the general leaderboard only; not used in ranked. |
| Ranks | Bronze, Silver, Gold, Platinum (fixed thresholds), Diamond, Master (percentile), Grandmaster (#1). Per topic. |
| Placements | Unranked until 5 settled bets on 5 different events in the topic. |
| Demerits | Refill a topic balance to $500 when nearly broke. At most 3 per topic per season. 1st is free, 2nd caps rank at Master, 3rd caps rank at Diamond. Every refill restarts placements. |
| Daily money | Removed. |
| First-bet match | Cut from $500 to about $25 per event. |

## Seasons

- **Each topic has its own season schedule. A season is one split** of the
  game's major league. Where a league has no splits, it's one stage or event
  cycle:

  | Topic | Follows |
  |---|---|
  | League of Legends | One LCS split. The last split of the year ends at Worlds. |
  | Rocket League | One RLCS split. The last split of the year ends at Worlds. |
  | Valorant | One VCT stage. The last stage of the year ends at Champions. |
  | Dota 2 | No single league. One cycle of the big tournament circuit, ending at a major event such as The International. |
  | Apex Legends (if added) | One ALGS split |
  | Counter-Strike | No single league. One Major cycle, about 6 months, ending at the Major. |
  | Topics with no league | A fixed default length (e.g. 12 weeks) |

- Seasons are set by an admin per topic: name, start, end.
- Most splits run about 2–4 months. In simulation, season length from 8 to
  16 weeks barely moved the spread of balances. Longer seasons, like a
  Counter-Strike Major cycle, may spread further, which is one reason rank
  thresholds are set per topic (see [Tuning](#tuning)).
- Short seasons keep demerits meaningful (3 per split) and let players who fall
  behind start fresh soon.
- **Off-season:** between a topic's seasons it has no ranked play.
  Inactivity decay is paused (see [Inactivity decay](#inactivity-decay)).
- At season end:
  - each player's final rank in each topic is recorded as their season rank;
  - topic balances, placements, demerits and caps reset;
  - general money keeps what was earned (see below).

## Money

### Topic money

- A player gets a topic balance the first time they bet in that topic in a season,
  starting at **$500**. Joining several topics is meant to pay off: each one is a
  fresh $500 each season.
- Topic money can only be staked on that topic's events (pool stakes and limit
  orders).
- **Topic net worth** = cash + money in open stakes (at cost) + money held by open
  limit orders. Ranks and demerit eligibility use net worth, so a player can't look
  broke while they still have money at stake.

### General money

- General money = for every topic and season, net worth minus any refill money.
- So it includes each topic's $500 start and everything won or lost after that,
  but **never** money from demerit refills.
- It can't be spent on bets and doesn't affect ranked. For now it only drives a
  general leaderboard. Cosmetics are on hold.
- Topics with more events will tend to earn players more general money. That's
  accepted.

### Removed

- The daily money stream is removed.
- The first-bet match drops from up to $500 to about **$25** (see
  [Activity incentives](#activity-incentives)).

## Ranks

Ranks are per topic and use topic net worth. The start is $500.

| Rank | Rule | Expected share of ranked players |
|---|---|---|
| Bronze | under 0.5× start (< $250) | ~25% |
| Silver | 0.5× to 1× ($250 to $500) | ~30% |
| Gold | 1× to 1.75× ($500 to $875) | ~25% |
| Platinum | 1.75× and up ($875+) | ~10% |
| Diamond | top 10% of ranked players in the topic, **and** at least the Platinum line | ~10% |
| Master | top 3% of ranked players in the topic, with at least 2 players (subject to the same Platinum floor) | ~3% |
| Grandmaster | the #1 ranked player in the topic who isn't capped below Grandmaster | 1 player |

Notes:

- Bronze to Platinum don't depend on how many players there are, so they work in
  small and large topics alike.
- Percentile ranks are worked out among **ranked** players in the topic, ignoring
  unranked players.
- The Platinum floor stops a weak season or a small topic from handing out Diamond
  to players who haven't grown their balance.
- Expected shares come from the simulation in the appendix and should be
  rechecked after season one.
- The thresholds above are **defaults**. Each topic can set its own (see
  [Tuning](#tuning)).

### Applying caps

A player's shown rank is the lower of:

1. the rank their net worth earns;
2. their demerit cap, if they have one.

Percentile ranks are worked out first. Then capped players are lowered, and the
spots they would have held are not handed to anyone else, except Grandmaster. For
Grandmaster, the highest player who isn't capped below it gets the spot.

## Placements

- A player is **unranked** in a topic until they have **5 settled bets on 5
  different events** in that topic.
- Each placement bet needs a minimum stake (proposed: **$10**), so nobody can place
  with five $1 bets.
- Voided events don't count.
- While unranked, the player's balance still changes normally. The UI shows
  progress, e.g. "Unranked (3/5)".
- **Every demerit refill restarts placements at 0/5.**

5 was chosen over 10 because in simulation only about 37% of active players
reached 10 settled bets in a season, compared with about 54% for 5.

## Demerits

A demerit refills a nearly broke topic balance back to $500.

- **Available when** topic net worth is below **$50** (10% of start).
- **Effect:** cash is set so that net worth becomes $500.
- **Limit:** 3 per topic per season.

| Demerit | Cost |
|---|---|
| 1st | Free. Placements restart. |
| 2nd | Rank capped at **Master** for the rest of the season in that topic. Placements restart. |
| 3rd | Rank capped at **Diamond** for the rest of the season in that topic. Placements restart. |

Design notes:

- **Scarcity is the point.** Three per season makes demerits an emergency option,
  not a way to keep rerolling.
- **Betting everything at long odds and refilling is limited:**
  - pool betting shortens the odds as soon as a big stake lands on the underdog;
  - there are only 3 tries;
  - the 2nd and 3rd tries cap the reward.
- **A refill can lift a Bronze player to Gold for a while, and that's accepted.**
  They have to redo placements, so an unskilled player will most likely place back
  into Bronze.
- Refill money never counts toward general money.
- After the 3rd demerit there are no more refills in that topic this season.

## Activity incentives

### First-bet match (decided)

- Keep the match on a player's first bet in each event, because it gets people to
  bet on events they otherwise wouldn't. Cut the cap from $500 to about **$25**.
- Each matched bet is worth roughly its match amount in expected profit. A very
  active player can therefore climb by volume. That's acceptable: the target is
  that activity reaches about Platinum.
- The match amount can be tuned per topic (see [Tuning](#tuning)).

### Inactivity decay

Inactivity decay stops players from banking a top rank and leaving. The decayed
money isn't destroyed. It goes to the bottom ranks through a daily stream.

**Decay**

- **Who:** Diamond, Master and Grandmaster players with no new bet in the topic for
  **14 days**.
- **How much:** **2% per day** of the net worth above the Platinum line.
  - Decay can never take a player below Platinum, so it removes a top rank without
    punishing past skill.
  - The rate is proposed and needs tuning.
- **Paused** while the topic has no open events (e.g. during international breaks)
  and during the off-season, so players aren't punished for a gap in the schedule.
- **Comes out of** cash first.
- **Stops** as soon as the player places a bet.
- Decayed money is removed from the player's general money.

**Bottom-rank daily stream**

- Decayed money goes into a per-topic **pool**.
- Each day the pool is split equally among **Bronze players who claim that day**.
- **Payout limits:**
  - each player gets at most **$10 a day** (proposed);
  - anything left over stays in the pool for the next day.
- The limit stops one whale's decay from launching a Bronze player into
  Gold overnight.
- **Eligibility:**
  - Unranked players don't get it, which keeps alt accounts and players
    mid-placements out.
  - Players who aren't active don't get it, since it has to be claimed.
- It works as a gentler alternative to a demerit: an active Bronze player can climb
  back without spending one.
- Money from the stream counts toward general money as normal winnings.
- **Effect on total money:** money moves from inactive top players to active
  bottom players. Decay adds no new money, so it doesn't push balances up and throw
  off the thresholds.
- **Risk: players deliberately staying in Bronze to collect it.** The daily limit
  keeps the payout small next to what climbing earns, so this shouldn't pay.

### Not yet decided

- **Daily claim for everyone.** Instead of interest on the whole balance, which
  mostly helps leaders and pays people for not playing: **0.25% of topic balance
  per day, minimum $1, maximum $3, and only if the player claims it**. It builds a
  login habit and is worth about $100–250 a season. It could merge with the
  bottom-rank stream into one daily claim. Unlike decay money, this is new money.
- **Weekly quests.** E.g. "bet on 3 events this week". Weekly rather than daily,
  because esports matches cluster on weekends.
- **Season rewards by rank.** Badges or profile borders. On hold with cosmetics.

## Tuning

There are two levers per topic, and either or both can be used:

| Lever | Changes | Use it when |
|---|---|---|
| **Rank thresholds** (Bronze, Silver, Gold and Platinum lines; Diamond and Master percentages) | Where players land, without changing how much money there is | The rank spread is off, e.g. too many players in Gold, or a long season spreads balances wider |
| **First-bet match amount** | How much new money comes in per event, which is what rewards activity | Activity is rewarded too much or too little compared with skill |

- Thresholds are expected to be the main lever. They're simple to adjust and are
  needed anyway, because topics have different season lengths and event counts.
- Change thresholds **between seasons**, not during one, so players' ranks don't
  shift under them without them doing anything.
- Store thresholds, percentages and the match amount on the topic's season, so
  each season records the rules it ran under.

## Leaderboards

- **Per topic, per season:** ranked players by topic net worth, showing rank tiers,
  plus an unranked section.
- **General:** players by general money, all time.

## Scale

- Fixed thresholds don't depend on player count.
- Percentile ranks need the ordering of ranked net worths in a topic. Compute them
  with one window query per topic (`percent_rank()` over net worth), or cache and
  refresh after each settlement.
- At 1,000 players per topic: Diamond is about 100 players, Master about 30, and
  Grandmaster 1.

## Data model sketch

Not final; included to show the shape.

- `seasons(id, topic_id, name, starts_at, ends_at, status, bronze_max, silver_max,
  gold_max, diamond_pct, master_pct, first_bet_match_cap)`
- `decay_pools(topic_id, season_id, balance)`
- `topic_balances(user_id, topic_id, season_id, cash, locked, demerits_used,
  placement_count, rank_cap, created_at)`, with primary key
  `(user_id, topic_id, season_id)`
- `placement_events(user_id, topic_id, season_id, event_id)`, for counting
  distinct events. It is cleared on refill.
- `season_ranks(user_id, topic_id, season_id, rank, net_worth, position)`,
  written at season end.
- `transactions` gets `topic_id` and `season_id`, and new types `DEMERIT_REFILL`
  `DAILY_CLAIM`, `DECAY` and `DECAY_STREAM`.
- General money can be computed from `topic_balances` and season history, or kept
  as a running total on `users`.
- Stakes and limit orders take money from (and pay back to) the topic balance, not
  the user's single balance.

## Open questions

1. Daily claim for everyone: adopt the capped version, merge it with the
   bottom-rank stream, or skip it?
2. Decay settings: wait 14 days? Take 2% a day? Pay Bronze at most $10 a day?
   Should the stream go to Bronze only, or also to Silver?
3. Should there be a minimum stake for placement bets, and is $10 the right amount?
4. Does the first-bet match apply during placements? (Proposal: yes.)
5. Should a topic need a minimum number of ranked players before percentile ranks
   switch on? (Proposal: no. The "at least 2 players" rule for Master and the
   Platinum floor cover small topics.)
6. What happens to existing balances when this launches? (Proposal: start
   season one fresh at $500 per topic. Existing balances become each player's
   opening general money.)

## Appendix: simulation

The simulation copied the betting habits of 45 real players (560 bets): how often
each player bet, how much of their balance they put on each bet, and real payout
odds. It assumed a 12-week season, no daily money, and a refill whenever a
player's balance fell below $50. Results are end-of-season balance as a multiple
of the start, for players with 5 or more bets, assuming players bet about half as
much once rank is at stake:

| First-bet match | 25th %ile | Median | 75th | 90th | 99th | Refilled at least once |
|---|---|---|---|---|---|---|
| none | 0.29× | 0.60× | 1.02× | 1.60× | 5.2× | 26% |
| up to $10 | 0.38× | 0.72× | 1.22× | 2.05× | 6.6× | 19% |
| **up to $25** | 0.49× | **0.90×** | 1.49× | 2.55× | 8.5× | 14% |
| up to $50 | 0.62× | 1.17× | 2.09× | 3.65× | 13.5× | 11% |
| up to $500 (current) | 1.04× | 2.45× | 6.96× | — | — | 7% |

Adding 0.1%, 0.25% or 0.5% daily interest on top of the $25 match raised the
median to 0.96×, 1.03× and 1.19×, and helped the top players the most.

Caveats:

- The sample is small.
- Each player's balance at bet time had to be reconstructed, so it's approximate.
- Outcomes were drawn independently of each other.
- Per-topic money and the new demerit rules weren't modelled.

Re-run after season one.
