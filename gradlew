#!/bin/sh

##############################################################################
##
##  Gradle start up script for POSIX generated placeholder
##
##############################################################################

DIR="$(cd "$(dirname "$0")" && pwd)"
java -classpath "$DIR/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
