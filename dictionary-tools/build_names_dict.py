# Engineered by uncoalesced
"""Load Public Domain and CC0 proper-noun tokens for folding into `dict_en_core.flc2`.

Replaces the removed standalone `names_dict.bin` and removes all attribution-required
gazetteer ingestion and informal/slang lists.

Permitted sources:
- US Census Bureau 1990 Surname & Given Name files (US Government Public Domain)
- Optional local CC0 Wikidata given/surname token files (`wikidata_given_tokens.txt`,
  `wikidata_surname_tokens.txt`) when supplied
- Curated global and Indian proper names (MIT, repo-authored)
"""

import os

TYPO_BLOCKLIST = frozenset({
    "alot", "teh", "hte", "adn", "thier", "untill", "definately", "seperate", "occured",
    "dont", "cant", "wont", "isnt", "arent", "hasnt", "havent", "didnt", "couldnt",
    "shouldnt", "wouldnt",
})

# Curated global & Indian given names and surnames (proper nouns only; zero slang).
CURATED_PROPER_NAMES = (
    # Common given names & surnames supplementing Census PD lists
    "rahul", "rohit", "amit", "rohan", "vikram", "aditya", "arjun", "rajesh",
    "suresh", "ramesh", "mahesh", "dinesh", "ganesh", "harish", "naresh",
    "mukesh", "ashok", "manoj", "sanjay", "ajay", "vijay", "prakash", "deepak",
    "sunil", "anil", "sachin", "sourav", "virat", "chetan", "ashwin", "ravindra",
    "abhishek", "akash", "akshay", "aman", "aniket", "ankit", "anurag",
    "aravind", "arvind", "ashish", "avinash", "ayush", "bharat", "bhavesh",
    "chirag", "darshan", "dhruv", "gaurav", "girish", "hemant", "hitesh",
    "ishaan", "ishan", "jagdish", "jitendra", "karan", "kartik", "karthik",
    "kaushik", "kishore", "krishna", "kunal", "lalit", "madhav", "manish",
    "mayank", "mohit", "mukund", "nakul", "naveen", "navin", "neeraj",
    "nikhil", "nilesh", "nitin", "pankaj", "parth", "pranav", "pranay",
    "prashant", "prateek", "praveen", "prithvi", "raghav", "rajan", "rajeev",
    "rajiv", "rakesh", "rishi", "ritesh", "ronit", "sameer", "samir",
    "sandeep", "sandip", "sarvesh", "saurabh", "shantanu", "shivam",
    "siddharth", "soham", "somesh", "srikar", "subhash", "sudhir", "suhas",
    "suraj", "swapnil", "tanmay", "tarun", "tejas", "tushar", "uday",
    "ujjwal", "umang", "umesh", "utkarsh", "vaibhav", "varun", "vasant",
    "vignesh", "vihan", "vijendra", "vimal", "vinay", "vineet", "vinod",
    "vipul", "vishal", "vishnu", "vivek", "yash", "yogesh",
    "priya", "pooja", "puja", "ananya", "sneha", "neha", "riya", "shreya",
    "divya", "kavya", "anjali", "meera", "deepa", "lakshmi", "swati", "sunita",
    "geeta", "gita", "aditi", "aishwarya", "akanksha", "alisha", "amrita",
    "anamika", "anita", "ankita", "anushka", "aparna", "archana", "aarti",
    "aruna", "asha", "avni", "bhavana", "bhavna", "chetna", "deepika",
    "deepti", "disha", "garima", "gayatri", "harini", "hema", "ishita",
    "janaki", "jyoti", "kamala", "kanika", "karishma", "kiran", "komal",
    "madhu", "madhuri", "malini", "manisha", "mansi", "nandini", "natasha",
    "nidhi", "nikita", "nisha", "pallavi", "payal", "prachi", "pragya",
    "pratibha", "preeti", "prerna", "rachana", "radha", "radhika", "ragini",
    "rajni", "rashmi", "rekha", "renuka", "richa", "ritika", "ritu", "roshni",
    "sakshi", "samiksha", "sangeeta", "sapna", "sarita", "saroj", "seema",
    "shalini", "shanta", "sheela", "shikha", "shilpa", "shivani", "shobha",
    "shraddha", "shruthi", "shruti", "simran", "smita", "sonal", "sonali",
    "sonia", "soumya", "sowmya", "srishti", "suchitra", "sudha", "sujata",
    "sukanya", "suman", "sumitra", "sunaina", "supriya", "surabhi", "sushma",
    "sushmita", "sweta", "tanvi", "tanya", "trisha", "upasana", "urvashi",
    "usha", "vaishali", "vandana", "varsha", "vidya", "vijaya", "vrinda",
    "yamini", "yashasvi",
    "sharma", "verma", "gupta", "singh", "kumar", "yadav", "mishra", "tiwari",
    "pandey", "patel", "shah", "mehta", "joshi", "desai", "kulkarni",
    "deshmukh", "patil", "shinde", "pawar", "chauhan", "rajput", "bhardwaj",
    "shukla", "tripathi", "dwivedi", "upadhyay", "dubey", "saxena",
    "bhatnagar", "mathur", "srivastava", "agarwal", "agrawal", "mittal",
    "bansal", "garg", "goel", "goyal", "jindal", "singhal", "maheshwari",
    "khandelwal", "bajaj", "ambani", "adani", "modi", "parikh", "solanki",
    "jadeja", "rathore", "sisodia", "shekhawat", "jadhav", "bhosale",
    "chavan", "salunkhe", "sawant", "gaikwad", "kamble", "lokhande",
    "wankhede", "tendulkar", "gavaskar", "gokhale", "ranade", "rao", "reddy",
    "naidu", "nair", "menon", "pillai", "nambiar", "iyer", "iyengar",
    "balasubramanian", "raman", "krishnan", "murthy", "bhat", "hegde",
    "shetty", "gowda", "kamath", "pai", "shenoy", "prabhu", "nayak",
    "acharya", "venkatesh", "venkataraman", "swaminathan", "subramanian",
    "narayanan", "viswanathan", "srinivasan", "raghavan", "kannan",
    "vijayan", "chandran", "gopal", "govind", "madhavan", "kesavan",
    "radhakrishnan", "ramachandran", "sundaram", "natarajan", "sankaran",
    "mahadevan", "parthasarathy", "seshadri", "mudaliar", "chettiar",
    "kurup", "warrier", "panicker", "namboodiri", "banerjee", "mukherjee",
    "chatterjee", "bose", "ghosh", "dutta", "chakraborty", "majumdar",
    "barua", "saikia", "gogoi", "bhattacharya", "ganguly", "goswami",
    "lahiri", "sanyal", "choudhury", "chowdhury", "biswas", "sarkar", "kundu",
    "mitra", "guha", "basu", "adhikari", "mohanty", "patnaik", "behera",
    "mohapatra", "hazarika", "kalita", "fernandes", "dsouza", "lobo",
    "pinto", "pereira", "rodrigues", "varghese", "kurian", "chacko", "koshy",
    "cherian", "oommen", "sequeira", "souza", "albuquerque", "carvalho",
    "menezes", "miranda", "noronha", "saldanha", "khan", "ahmed", "siddiqui",
    "qureshi", "ansari", "shaikh", "sheikh", "syed", "mirza", "baig",
    "malik", "hassan", "hussain", "farooqui", "usmani", "abbasi", "hashmi",
    "rizvi", "zaidi", "kazmi", "naqvi", "jafri", "joel",
)


def _clean_token(raw):
    token = raw.strip().lower()
    if (
        not token
        or not token.isascii()
        or not token.isalpha()
        or not (2 <= len(token) <= 24)
        or token in TYPO_BLOCKLIST
    ):
        return None
    return token


def load_census_pd_names(sources_dir=r"E:\gtmp\dict-sources", max_surnames=20_000, max_given=6_000):
    """Load US Census 1990 Public Domain surname and given name lists.

    Capped to keep the combined Tier 2 proper-noun tail compact while covering
    the overwhelming majority of English-world personal names.
    """
    names = set()
    specs = [
        ("census1990_last.txt", max_surnames),
        ("census1990_male.txt", max_given // 2),
        ("census1990_female.txt", max_given // 2),
    ]
    for filename, limit in specs:
        path = os.path.join(sources_dir, filename)
        if not os.path.exists(path):
            continue
        added = 0
        with open(path, "r", encoding="latin-1") as f:
            for line in f:
                if added >= limit:
                    break
                parts = line.split()
                if not parts:
                    continue
                token = _clean_token(parts[0])
                if token:
                    names.add(token)
                    added += 1
    return names


def load_wikidata_cc0_names(sources_dir=r"E:\gtmp\dict-sources"):
    """Load optional CC0 Wikidata given/surname token files when present."""
    names = set()
    for fn in ("wikidata_given_tokens.txt", "wikidata_surname_tokens.txt"):
        path = os.path.join(sources_dir, fn)
        if not os.path.exists(path):
            continue
        with open(path, "r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("#"):
                    continue
                token = _clean_token(line)
                if token:
                    names.add(token)
    return names


def load_all_proper_nouns(sources_dir=r"E:\gtmp\dict-sources", max_surnames=20_000, max_given=6_000):
    """Return combined set of PD/CC0/MIT proper noun tokens (no GeoNames, no slang)."""
    names = set()
    for w in CURATED_PROPER_NAMES:
        token = _clean_token(w)
        if token:
            names.add(token)
    names.update(load_census_pd_names(sources_dir, max_surnames=max_surnames, max_given=max_given))
    names.update(load_wikidata_cc0_names(sources_dir))
    return names


if __name__ == "__main__":
    all_names = load_all_proper_nouns()
    print(f"Loaded {len(all_names)} clean PD/CC0/MIT proper nouns")
