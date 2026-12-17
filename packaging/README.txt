To build the installer bundles you need install4j 11.0.5. Edit pom.xml to change
the <install4j.home> property to the install4j folder on your machine.

Don't forget to uncomment the java-doc execution block, too.

Then run:

	mvn clean install 

The installers will be created in the target/media subdirectory.
It's no longer necessary to run "mvn install4j:compile" as that task has
been scheduled to run automatically in the "compile" phase.

Java runtime bundles:

The Windows and macOS installers contain their own Java 25 runtime. The bundle
for each media file is set in src/main/install4j/Cytoscape.install4j
(includedJre). Up to install4j 10 the installers downloaded it during
installation instead, which install4j 11 no longer supports.

The three bundles must be in the local install4j bundle folder before building
(~/.local/share/install4j/v11/jres on Linux, ~/Library/Application
Support/install4j/v11/jres on macOS), otherwise install4jc stops with "Could
not find JRE bundle file". To create them there on Linux:

	./make-jre-bundles.sh jdk-25.0.5.1+2 ~/.local/share/install4j/v11/jres

For a newer Java update, also change the version in Cytoscape.install4j.

For an unsigned local test build without the bundles, run:

	mvn package -Dinstall4j.disableBundling=true -Dinstall4j.disableSigning=true

Machines that use those installers need Java 25 installed already.

Note to Windows developers:

You'll run into two kinds of trouble. 

First, Maven doesn't deal well with blanks in path names. This causes
problems when Install4J installs into "C:\Program Files", which is 
its default. It also causes trouble if your cytoscape-gui-distribution
repo is in a user directory that contains a blank (e.g., 
"C:\Users\Elmer Fudd"). In both cases, you can solve the problem 
by creating soft links (e.g., C:\ProgramFiles and C:\Users\ElmerFudd)
that refer to the actual directories 
(e.g., mkdir /d C:\ProgramFiles "C:\Program Files"). You'll use 
the links in the <install4j.executable> property and in the name
of your working directory when you're executing Maven.

Second, when Maven checks the <install4j.executable> property, it's
looking for an exact file name match. You must supply the .EXE 
suffix (e.g., C:\ProgramFiles\install4j6\bin\install4jc.exe).

