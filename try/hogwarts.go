package main

import "fmt"

// The people and their story. seed.go acts it out through FlowPay's front door.

// everyonesPassword opens every account below, on this computer only.
const everyonesPassword = "Caput-Draconis-1991"

// paise are hundredths of a rupee.
type paise int

const rupee paise = 100

func (p paise) String() string { return fmt.Sprintf("%d.%02d", p/rupee, p%rupee) }

// ending is how somebody's identity check turns out.
type ending string

const (
	verified ending = "verified"
	// declined: a PAN with the digits 0000.
	declined ending = "declined"
	// waiting: a PAN with the digits 9999, for which the registry never answers.
	waiting ending = "still being checked"
	// noForm: signed up and never filled in the form.
	noForm ending = "hasn't applied"
)

type person struct {
	first, last string
	// born is year-month-day. The PAN's fourth letter is P for a person, its fifth their surname's.
	born, pan string
	ending    ending
}

func (p person) name() string { return p.first + " " + p.last }

func (p person) email() string { return lower(p.first) + "." + lower(p.last) + "@hogwarts.test" }

var (
	harry    = person{"Harry", "Potter", "1980-07-31", "HGRPP1981L", verified}
	ron      = person{"Ron", "Weasley", "1980-03-01", "RONPW1980B", verified}
	hermione = person{"Hermione", "Granger", "1979-09-19", "SPWPG1995J", verified}
	fred     = person{"Fred", "Weasley", "1978-04-01", "WWWPW0093G", verified}
	luna     = person{"Luna", "Lovegood", "1981-02-13", "QBLPL1313L", verified}
	hagrid   = person{"Rubeus", "Hagrid", "1928-12-06", "FLFPH1991R", verified}
	draco    = person{"Draco", "Malfoy", "1980-06-05", "SLYPM1980M", verified}
	snape    = person{"Severus", "Snape", "1960-01-09", "HBPPS0394S", verified}

	tom     = person{"Tom", "Riddle", "1926-12-31", "HRXPR0000V", declined}
	peter   = person{"Peter", "Pettigrew", "1960-09-01", "RATPP9999W", waiting}
	myrtle  = person{"Myrtle", "Warren", "", "", noForm}
	people  = []person{harry, ron, hermione, fred, luna, hagrid, draco, snape, tom, peter, myrtle}
	theHead = person{first: "Albus", last: "Dumbledore"} // an admin: no wallet, sees the daybook
)

// Stripe's own test cards.
const (
	workingCard = "pm_card_visa"
	brokenCard  = "pm_card_chargeDeclined"
)

type topUp struct {
	who    person
	amount paise
	card   string
	// refused: FlowPay says no before the card is asked, as it is over a limit.
	refused bool
	line    string
}

var topUps = []topUp{
	{harry, 5000 * rupee, workingCard, false, "Harry goes down to his vault at Gringotts"},
	{harry, 1500 * rupee, workingCard, false, "Harry goes back, he forgot the sweets"},
	{hermione, 3000 * rupee, workingCard, false, "Hermione changes her parents' pounds"},
	{ron, 500 * rupee, brokenCard, false, "Ron's card is as broken as his wand"},
	{fred, 1500 * rupee, workingCard, false, "Fred empties the joke shop's till"},
	{luna, 600 * rupee, workingCard, false, "Luna sells a week of The Quibbler"},
	{hagrid, 800 * rupee, workingCard, false, "Hagrid finds coins in his coat, under the dormice"},
	{snape, 2500 * rupee, workingCard, false, "Snape is paid, and is not pleased"},
	{draco, 5000 * rupee, workingCard, false, "Draco writes to his father"},
	{draco, 4500 * rupee, workingCard, false, "Draco writes to his father again"},
	{draco, 1000 * rupee, workingCard, true, "Draco writes once more, and FlowPay says no"},
}

type transfer struct {
	from, to person
	amount   paise
	note     string
}

var transfers = []transfer{
	{harry, ron, 1200 * rupee, "For a new wand. Don't tell your mum."},
	{harry, hermione, 250 * rupee, "Butterbeer, my round"},
	{hermione, ron, 9950, "Quills. Please use them."},
	{ron, fred, 349 * rupee, "Two boxes of Puking Pastilles"},
	{harry, hagrid, 500 * rupee, "Dinner for Fluffy"},
	{hagrid, harry, 150 * rupee, "Yeh left yer change. An' a rock cake."},
	{draco, snape, 2000 * rupee, "From Father. For the potions cupboard."},
	{snape, harry, 1 * rupee, "Detention. Bring this coin."},
	{luna, harry, 75 * rupee, "Against the Nargles"},
	{hermione, luna, 120 * rupee, "The Quibbler, one year. Don't tell anyone."},
	{fred, harry, 1000 * rupee, "Your first share of the joke shop"},
	{hagrid, hermione, 6050, "Fer the book on dragons"},
	{ron, harry, 5 * rupee, "Paying you back, bit by bit"},
	{draco, harry, 10 * rupee, "Buy some new glasses, Potter"},
}

// knows is what somebody calls somebody else in their own address book.
type knows struct {
	who, whom person
	as        string
}

var acquaintances = []knows{
	{harry, ron, "Ron"},
	{harry, hermione, "Hermione"},
	{harry, hagrid, "Hagrid"},
	{harry, fred, "Fred"},
	{harry, luna, "Luna"},
	{harry, snape, "Professor Snape"},
	{harry, draco, "Malfoy"},
	{ron, harry, "Harry"},
	{ron, hermione, "Hermione"},
	{ron, fred, "Fred"},
	{ron, hagrid, "Hagrid"},
	{hermione, harry, "Harry"},
	{hermione, ron, "Ron"},
	{hermione, luna, "Luna"},
	{hermione, hagrid, "Hagrid"},
	{fred, ron, "Little brother Ron"},
	{fred, harry, "Harry"},
	{luna, harry, "Harry Potter"},
	{luna, hermione, "Hermione"},
	{hagrid, harry, "Harry"},
	{hagrid, hermione, "Hermione"},
	{draco, snape, "Professor Snape"},
	{draco, harry, "Potter"},
	{snape, harry, "Potter"},
	{snape, draco, "Draco"},
}

// endBalances is what everybody with a wallet must have once the story is over.
func endBalances() map[person]paise {
	balances := make(map[person]paise)
	for _, t := range topUps {
		if t.card == workingCard && !t.refused {
			balances[t.who] += t.amount
		}
	}
	for _, t := range transfers {
		balances[t.from] -= t.amount
		balances[t.to] += t.amount
	}
	return balances
}
