FROM tomcat:10.1-jdk21
WORKDIR /app
COPY src ./src
RUN rm -rf /usr/local/tomcat/webapps/* \
 && cp -r src/main/webapp /usr/local/tomcat/webapps/HireLocal \
 && mkdir -p /usr/local/tomcat/webapps/HireLocal/WEB-INF/classes \
 && javac -encoding UTF-8 -cp "/usr/local/tomcat/lib/*:/usr/local/tomcat/webapps/HireLocal/WEB-INF/lib/*" \
    -d /usr/local/tomcat/webapps/HireLocal/WEB-INF/classes $(find src/main/java -name "*.java")
