require 'fileutils'

module DocumentationReports
  def self.add_redirect(directory, required: true, source_directory: File.expand_path('../..', __dir__))
    page = File.join(directory, 'haishinkit', 'index.html')
    unless File.file?(page) && File.read(page).match?(/id=["']streaming-compatibility["']/)
      return false unless required

      raise 'Generated HaishinKit documentation is missing the compatibility report anchor'
    end

    # Report images use paths relative to the generated module page.
    assets = Dir.glob(File.join(source_directory, 'haishinkit', 'reports', '*')).select do |path|
      File.file?(path) && %w[.png .svg .json].include?(File.extname(path))
    end
    unless assets.empty?
      report_assets = File.join(File.dirname(page), 'reports')
      FileUtils.mkdir_p(report_assets)
      FileUtils.cp(assets, report_assets)
    end

    destination = File.join(directory, 'reports')
    FileUtils.mkdir_p(destination)
    File.write(File.join(destination, 'index.html'), <<~HTML)
      <!doctype html>
      <html lang="en">
      <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Streaming compatibility report — HaishinKit</title>
        <link rel="canonical" href="../haishinkit/index.html#streaming-compatibility">
        <meta http-equiv="refresh" content="0;url=../haishinkit/index.html#streaming-compatibility">
      </head>
      <body>
        <p>The report is now part of the HaishinKit documentation.</p>
        <p><a href="../haishinkit/index.html#streaming-compatibility">Read the streaming compatibility report</a></p>
      </body>
      </html>
    HTML
  end
end
